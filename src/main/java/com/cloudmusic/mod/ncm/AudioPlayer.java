package com.cloudmusic.mod.ncm;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Header;
import javazoom.jl.player.Player;
import com.cloudmusic.mod.jflac.FLACDecoder;
import com.cloudmusic.mod.jflac.frame.Frame;
import com.cloudmusic.mod.jflac.io.RandomFileInputStream;
import com.cloudmusic.mod.jflac.metadata.StreamInfo;
import com.cloudmusic.mod.jflac.util.ByteData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.sound.sampled.*;
import java.io.*;

/**
 * MP3 (JLayer) + FLAC (built-in jflac decoder) playback.
 * Download → cache with correct extension → play.
 */
public class AudioPlayer {

    private static final Logger LOG = LogManager.getLogger(AudioPlayer.class);
    private static final File CACHE_DIR = new File("MusicCache");

    private volatile boolean playing;
    private volatile boolean paused;
    private volatile boolean finished;
    // 1=sequential(default), 2=shuffle, 3=repeat-one
    public volatile int playMode = 1;
    public volatile boolean playNextOnFinish; // set true when sequential/shuffle song ends
    private volatile float totalTimeMillis = 1f;
    private volatile float volume = 0.5f;
    private volatile float bytesPerMs = 16f;
    private volatile boolean cancelled;
    private volatile int generation;

    private final Object lock = new Object();
    private long resumeOffsetMs;
    private volatile long playStartTime;
    private Thread playThread;
    private Player jlayerPlayer;
    private FileInputStream currentStream;
    private SourceDataLine flacLine;
    private long songId;
    private String lastUrl;

    // ===== public API =====

    public void prepareToPlay() {
        synchronized (lock) {
            stopInternal();
            playing = true;
            paused = false;
            finished = false;
            playNextOnFinish = false; // cancel pending auto-next on manual play
            resumeOffsetMs = 0;
            playStartTime = System.currentTimeMillis();
        }
    }

    private String fileExt = "mp3";

    public void play(String urlStr, String type, long songId) {
        synchronized (lock) {
            stopInternal();
            this.lastUrl = urlStr;
            this.fileExt = (type != null && !type.isEmpty()) ? type.toLowerCase() : "mp3";
            this.songId = songId;
            this.finished = false;
            this.resumeOffsetMs = 0;
            playStartTime = System.currentTimeMillis();
            startPlayback();
        }
    }

    // ===== controls =====

    public void pause() {
        synchronized (lock) {
            if (!playing || paused) return;
            resumeOffsetMs = resumeOffsetMs + (System.currentTimeMillis() - playStartTime);
            paused = true;
            if (jlayerPlayer != null) { jlayerPlayer.close(); jlayerPlayer = null; }
            if (flacLine != null) { flacLine.stop(); flacLine.close(); flacLine = null; }
        }
    }

    public void unpause() {
        synchronized (lock) {
            if (!paused) return;
            playStartTime = System.currentTimeMillis();
            startPlayback();
        }
    }

    public void stop() {
        synchronized (lock) {
            stopInternal();
            finished = true;
        }
    }

    public void seek(float percent) {
        synchronized (lock) {
            if (totalTimeMillis <= 0) return;
            long targetMs = (long)(totalTimeMillis * Math.max(0, Math.min(1, percent)));
            resumeOffsetMs = targetMs;
            boolean wasPlaying = (playing && !paused);
            if (jlayerPlayer != null) { jlayerPlayer.close(); jlayerPlayer = null; }
            if (flacLine != null) {
                flacLine.stop(); flacLine.close(); flacLine = null;
            }
            cancelled = true;
            if (playThread != null) playThread.interrupt();
            try { if (currentStream != null) currentStream.close(); } catch (Exception ignored) {}
            currentStream = null;
            if (wasPlaying) startPlayback();
            else { playing = false; paused = true; playStartTime = System.currentTimeMillis(); }
        }
    }

    // ===== state =====

    public boolean isPlaying()  { return playing && !paused; }
    public boolean isPausing()  { return paused; }
    public boolean isFinished() { return finished; }

    public float getCurrentTimeMillis() {
        // Prefer hardware audio position — stays accurate under chunk-loading lag
        if (flacLine != null && flacLine.isOpen()) {
            long pos = flacLine.getMicrosecondPosition();
            if (pos >= 0) return resumeOffsetMs + pos / 1000f;
        }
        if (playing && !paused) return resumeOffsetMs + (System.currentTimeMillis() - playStartTime);
        return resumeOffsetMs;
    }

    public float getTotalTimeMillis() { return totalTimeMillis; }

    public void setVolume(float v) {
        this.volume = Math.max(0, Math.min(1, v));
        // Apply gain to the active FLAC line if open
        SourceDataLine line = this.flacLine;
        if (line != null && line.isOpen()) {
            applyGain(line, this.volume);
        }
    }
    public float getVolume() { return volume; }

    /**
     * Apply volume to a SourceDataLine via MASTER_GAIN hardware control.
     * The mod uses an independent JavaSound audio pipeline — MC's native
     * volume settings do not affect it, avoiding conflicts.
     */
    private static void applyGain(SourceDataLine line, float vol) {
        try {
            if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl ctrl = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                float minDb = ctrl.getMinimum();
                float maxDb = ctrl.getMaximum();

                float db;
                if (vol >= 1.0f) {
                    db = maxDb;
                } else if (vol <= 0.0f) {
                    db = minDb;
                } else {
                    float attenuation = (float) (20.0 * Math.log10(vol));
                    db = maxDb + attenuation;
                    if (db < minDb) db = minDb;
                }
                ctrl.setValue(db);
            }
        } catch (Exception ignored) {
            // MASTER_GAIN not available
        }
    }

    // ===== internal =====

    private void stopInternal() {
        cancelled = true;
        playing = false;
        paused = false;
        resumeOffsetMs = 0;
        if (jlayerPlayer != null) { jlayerPlayer.close(); jlayerPlayer = null; }
        if (flacLine != null) { flacLine.stop(); flacLine.close(); flacLine = null; }
        if (playThread != null) playThread.interrupt();
        try { if (currentStream != null) currentStream.close(); } catch (Exception ignored) {}
        currentStream = null;
    }

    private void startPlayback() {
        cancelled = true;
        if (jlayerPlayer != null) { jlayerPlayer.close(); jlayerPlayer = null; }
        if (flacLine != null) { flacLine.stop(); flacLine.close(); flacLine = null; }
        if (playThread != null) playThread.interrupt();
        try { if (currentStream != null) currentStream.close(); } catch (Exception ignored) {}
        currentStream = null;

        cancelled = false;
        generation++;
        final int myGen = generation;
        playing = true;
        paused = false;
        playStartTime = System.currentTimeMillis();
        final long[] skipMs = { resumeOffsetMs }; // mutable for repeat loop
        final long mySongId = this.songId;
        final String myUrl = this.lastUrl;

        // Use type from API response, not URL (already lowered)
        final String expectedExt = this.fileExt;
        // Mutable holder — CDN may serve a different format than the API claims
        final String[] actualExt = { expectedExt };

        playThread = new Thread(() -> {
            try {
                if (cancelled || generation != myGen || mySongId != songId) return;
                if (!CACHE_DIR.exists()) CACHE_DIR.mkdirs();
                File cacheFile = new File(CACHE_DIR, mySongId + "." + actualExt[0]);
                if (!cacheFile.exists()) downloadFile(myUrl, cacheFile);

                if (cancelled || generation != myGen || mySongId != songId) return;

                // Validate + auto-correct extension (CDN may serve FLAC for an .mp3 URL)
                String detected = detectRealAudioFormat(cacheFile);
                if (detected == null) {
                    cacheFile.delete();
                    throw new IOException("Downloaded file is not valid audio: " + cacheFile.getName());
                }
                if (!detected.equals(actualExt[0])) {
                    // Rename to match actual format
                    File corrected = new File(CACHE_DIR, mySongId + "." + detected);
                    cacheFile.renameTo(corrected);
                    cacheFile = corrected;
                    actualExt[0] = detected;
                    LOG.info("Corrected audio format: {} → {}", cacheFile.getName(), detected);
                }

                do {
                    finished = false;
                    playNextOnFinish = false;
                    resumeOffsetMs = skipMs[0];
                    playStartTime = System.currentTimeMillis();

                    if ("flac".equals(actualExt[0])) {
                        playFlac(cacheFile, skipMs[0], myGen, mySongId);
                    } else {
                        playMp3(cacheFile, skipMs[0], myGen, mySongId);
                    }
                    skipMs[0] = 0; // subsequent repeats start from beginning
                } while (playMode == 3 && !cancelled && !paused && generation == myGen && songId == mySongId);

                // Sequential / shuffle: signal to play next song
                if (playMode <= 2 && !cancelled && generation == myGen && songId == mySongId) {
                    playNextOnFinish = true;
                }

            } catch (Exception e) {
                if (!cancelled) {
                    LOG.error("Playback error for song {}: {}", mySongId, e.toString());
                    // Delete corrupt/incomplete cache so next play re-downloads
                    File badFile = new File(CACHE_DIR, mySongId + "." + actualExt[0]);
                    if (badFile.exists()) badFile.delete();
                    // Also clean up if the file was renamed to the other format
                    String otherExt = "flac".equals(actualExt[0]) ? "mp3" : "flac";
                    File altFile = new File(CACHE_DIR, mySongId + "." + otherExt);
                    if (altFile.exists()) altFile.delete();
                }
                finished = true;
            } finally {
                synchronized (lock) {
                    if (generation == myGen) playing = false;
                    jlayerPlayer = null;
                    if (flacLine != null) { flacLine.close(); flacLine = null; }
                    try { if (currentStream != null) currentStream.close(); } catch (Exception ignored) {}
                    currentStream = null;
                }
            }
        }, "AudioPlayer");
        playThread.setDaemon(true);
        playThread.setPriority(Thread.MAX_PRIORITY); // avoid chunk-loading lag
        playThread.start();
    }

    private void playMp3(File mp3, long skipMs, int myGen, long mySongId) throws Exception {
        totalTimeMillis = readMp3Duration(mp3);
        FileInputStream fis = new FileInputStream(mp3);
        Bitstream bitstream = new Bitstream(fis);
        javazoom.jl.decoder.Decoder decoder = new javazoom.jl.decoder.Decoder();

        // Read first header to get format
        javazoom.jl.decoder.Header firstHeader = bitstream.readFrame();
        if (firstHeader == null) { fis.close(); return; }
        int sampleRate = firstHeader.frequency();
        int channels = (firstHeader.mode() == javazoom.jl.decoder.Header.SINGLE_CHANNEL) ? 1 : 2;

        // Skip by decoding frames up to skipMs
        long skippedMs = 0;
        while (skippedMs < skipMs && !cancelled) {
            javazoom.jl.decoder.Header h = bitstream.readFrame();
            if (h == null) break;
            javazoom.jl.decoder.SampleBuffer buf = (javazoom.jl.decoder.SampleBuffer) decoder.decodeFrame(h, bitstream);
            if (buf != null) {
                int frameMs = buf.getBufferLength() * 1000 / (buf.getSampleFrequency() * buf.getChannelCount());
                skippedMs += frameMs;
            }
            bitstream.closeFrame();
        }
        resumeOffsetMs = skippedMs;

        if (cancelled || generation != myGen || mySongId != songId) { fis.close(); return; }
        if (paused) { fis.close(); return; }

        // Set up audio output via SourceDataLine (supports volume control)
        AudioFormat pcmFmt = new AudioFormat(sampleRate, 16, channels, true, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, pcmFmt);
        if (!AudioSystem.isLineSupported(info)) {
            pcmFmt = new AudioFormat(sampleRate, 16, channels, true, true);
            info = new DataLine.Info(SourceDataLine.class, pcmFmt);
        }
        SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
        line.open(pcmFmt, Math.max(line.getBufferSize(), 8192)); // large buffer avoids chunk-load stutter
        applyGain(line, volume);
        synchronized (lock) {
            flacLine = line;
            playStartTime = System.currentTimeMillis();
        }
        line.start();

        try {
            while (!cancelled && !paused && generation == myGen && songId == mySongId) {
                javazoom.jl.decoder.Header h = bitstream.readFrame();
                if (h == null) break;
                javazoom.jl.decoder.SampleBuffer buf = (javazoom.jl.decoder.SampleBuffer) decoder.decodeFrame(h, bitstream);
                if (buf != null) {
                    short[] samples = buf.getBuffer();
                    int len = buf.getBufferLength();
                    // Convert short[] to byte[] for line.write()
                    byte[] pcm = new byte[len * 2];
                    for (int i = 0; i < len; i++) {
                        short s = samples[i];
                        pcm[i * 2] = (byte)(s & 0xFF);
                        pcm[i * 2 + 1] = (byte)((s >> 8) & 0xFF);
                    }
                    line.write(pcm, 0, pcm.length);
                }
                bitstream.closeFrame();
            }
            line.drain();
        } finally {
            line.close();
            synchronized (lock) { if (flacLine == line) flacLine = null; }
            fis.close();
        }

        finished = true;
    }

    // ==================== FLAC — direct jflac decoder ====================

    private void playFlac(File flacFile, long skipMs, int myGen, long mySongId) throws Exception {
        RandomFileInputStream rfis = new RandomFileInputStream(flacFile);
        FLACDecoder decoder = new FLACDecoder(rfis);

        // --- read stream info ---
        StreamInfo streamInfo = decoder.readStreamInfo();
        // Consume all remaining metadata blocks (VorbisComment, Picture, etc.)
        // so the bitstream is positioned exactly at the first audio frame.
        // Without this, findFrameSync() may false-match metadata bytes as
        // frame headers, producing noise.
        if (!streamInfo.isLast()) {
            decoder.readMetadata(streamInfo);
        }

        int sampleRate = streamInfo.getSampleRate();
        int channels = streamInfo.getChannels();
        int bitsPerSample = streamInfo.getBitsPerSample();
        long totalSamples = streamInfo.getTotalSamples();
        totalTimeMillis = (totalSamples > 0)
                ? totalSamples * 1000f / sampleRate
                : flacFile.length() * 8000f / (sampleRate * channels * bitsPerSample);

        if (cancelled || generation != myGen || mySongId != songId) { rfis.close(); return; }

        // --- seek ---
        if (skipMs > 0) {
            long targetSample = (long)(skipMs / 1000.0 * sampleRate);
            try {
                decoder.seek(targetSample);
            } catch (Exception ignored) {
                // seek not supported for non-seekable streams; skip by decoding
            }
            resumeOffsetMs = targetSample * 1000L / sampleRate;
        } else {
            resumeOffsetMs = 0;
        }

        if (cancelled || generation != myGen || mySongId != songId) { rfis.close(); return; }

        // --- set up audio output ---
        // Always use 16-bit signed little-endian PCM for maximum sound card compatibility
        AudioFormat pcmFmt = new AudioFormat(sampleRate, 16, channels, true, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, pcmFmt);
        if (!AudioSystem.isLineSupported(info)) {
            // Fallback: try big-endian
            pcmFmt = new AudioFormat(sampleRate, 16, channels, true, true);
            info = new DataLine.Info(SourceDataLine.class, pcmFmt);
        }
        SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
        line.open(pcmFmt, Math.max(line.getBufferSize(), 8192)); // large buffer avoids chunk-load stutter
        applyGain(line, volume); // apply current volume setting
        synchronized (lock) {
            flacLine = line;
            playStartTime = System.currentTimeMillis();
        }
        if (paused || cancelled) { line.close(); rfis.close(); return; }
        line.start();

        try {
            while (!cancelled && !paused && generation == myGen && songId == mySongId) {
                Frame frame = decoder.readNextFrame();
                if (frame == null || decoder.isEOF()) break;

                ByteData raw = decoder.decodeFrame(frame, null);
                byte[] pcm;
                int pcmLen;

                if (bitsPerSample == 16) {
                    // Direct pass-through — jflac outputs 16-bit LE interleaved
                    pcm = raw.getData();
                    pcmLen = raw.getLen();
                } else {
                    // Convert non-16-bit to 16-bit LE interleaved
                    // Calculate exact output size to avoid buffer overflow
                    int bytesPerSrcSample = bitsPerSample / 8;
                    int samples = raw.getLen() / (channels * bytesPerSrcSample);
                    int outSize = samples * channels * 2; // 2 bytes per 16-bit sample
                    ByteData convertBuf = new ByteData(outSize + 256); // safety margin
                    pcm = convertTo16Bit(raw, channels, bitsPerSample, convertBuf);
                    pcmLen = convertBuf.getLen();
                }

                line.write(pcm, 0, pcmLen);
            }

            line.drain();
        } finally {
            line.close();
            synchronized (lock) { if (flacLine == line) flacLine = null; }
            rfis.close();
        }

        finished = true;
    }

    /**
     * Convert raw PCM bytes (8-bit unsigned or 24-bit signed LE) to 16-bit signed LE.
     * Writes result into convertBuf; returns convertBuf.getData().
     */
    private static byte[] convertTo16Bit(ByteData raw, int channels, int bitsPerSample, ByteData convertBuf) {
        convertBuf.setLen(0);
        byte[] src = raw.getData();
        int srcLen = raw.getLen();
        int bytesPerSrcSample = bitsPerSample / 8;
        int samples = srcLen / (channels * bytesPerSrcSample);

        for (int s = 0; s < samples; s++) {
            for (int ch = 0; ch < channels; ch++) {
                int offset = (s * channels + ch) * bytesPerSrcSample;
                int sample;
                if (bitsPerSample == 8) {
                    // unsigned 8-bit → signed 16-bit
                    sample = ((src[offset] & 0xFF) - 128) << 8;
                } else { // bitsPerSample == 24
                    // Read 24-bit signed LE as unsigned 24-bit, then truncate to 16-bit.
                    // Using & 0xFF on ALL bytes prevents Java sign extension from
                    // contaminating bits 24-31, which would produce noise.
                    int sample24 = (src[offset] & 0xFF)
                                 | ((src[offset + 1] & 0xFF) << 8)
                                 | ((src[offset + 2] & 0xFF) << 16);
                    sample = (short) (sample24 >> 8); // take upper 16 bits, cast to signed
                }
                // Write as 16-bit little-endian
                convertBuf.append((byte) (sample & 0xFF));
                convertBuf.append((byte) ((sample >> 8) & 0xFF));
            }
        }
        return convertBuf.getData();
    }

    // ==================== MP3 helpers ====================

    private float readMp3Duration(File mp3) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(mp3);
            Bitstream bs = new Bitstream(fis);
            Header h = bs.readFrame();
            if (h != null) {
                int br = h.bitrate();
                if (br <= 0) {
                    // free-format or invalid bitrate — can't estimate duration
                    LOG.warn("MP3 bitrate is {} for {}, using fallback", br, mp3.getName());
                } else {
                    bytesPerMs = br / 8000f;
                    float d = mp3.length() / bytesPerMs;
                    if (d > 0 && d < 7200000) return d;
                }
            }
        } catch (Exception e) {
            LOG.warn("Failed to read MP3 header from {}: {}", mp3.getName(), e.toString());
        } finally {
            try { if (fis != null) fis.close(); } catch (Exception ignored) {}
        }
        bytesPerMs = 16f;
        return mp3.length() / 16f;
    }

    private void downloadFile(String urlStr, File dest) throws IOException {
        LOG.info("Downloading: " + urlStr);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                new java.net.URL(urlStr).openConnection();
        conn.setConnectTimeout(10000); conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        conn.setRequestProperty("Referer", "https://music.163.com/");

        // Check HTTP status before reading body
        int status = conn.getResponseCode();
        if (status < 200 || status >= 300) {
            conn.disconnect();
            throw new IOException("HTTP " + status + " for " + urlStr);
        }

        String contentType = conn.getContentType();
        if (contentType != null && contentType.startsWith("text/html")) {
            conn.disconnect();
            throw new IOException("Server returned HTML instead of audio (content-type: " + contentType + ")");
        }

        InputStream in = conn.getInputStream();
        FileOutputStream out = new FileOutputStream(dest);
        boolean complete = false;
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1 && !cancelled) {
                out.write(buf, 0, n);
            }
            complete = !cancelled; // finished normally (not cancelled, no timeout)
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { in.close(); } catch (Exception ignored) {}
            conn.disconnect();
            // Delete partial file if download didn't complete
            if (!complete) {
                dest.delete();
                LOG.warn("Deleted partial download: {}", dest.getName());
            }
        }
    }

    /**
     * Detect the real audio format from magic bytes.
     * @return "mp3", "flac", or null if neither.
     * "mp3" match: starts with ID3 tag, or MPEG sync word (0xFF followed by 0xE0+).
     * "flac" match: starts with "fLaC".
     */
    private static String detectRealAudioFormat(File file) {
        if (file.length() < 4) return null;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] magic = new byte[4];
            int read = fis.read(magic);
            if (read < 4) return null;

            // FLAC: "fLaC"
            if (magic[0] == 'f' && magic[1] == 'L' && magic[2] == 'a' && magic[3] == 'C')
                return "flac";

            // MP3: ID3v2 tag or MPEG sync word
            if (magic[0] == 'I' && magic[1] == 'D' && magic[2] == '3')
                return "mp3";
            if ((magic[0] & 0xFF) == 0xFF && (magic[1] & 0xE0) == 0xE0)
                return "mp3";

            return null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
