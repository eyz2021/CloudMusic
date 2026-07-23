package com.cloudmusic.mod.ncm;

import com.cloudmusic.mod.Config;
import com.cloudmusic.mod.api.CloudMusicAPI;
import com.cloudmusic.mod.ncm.dto.Music;
import com.cloudmusic.mod.ncm.dto.PlayList;
import com.cloudmusic.mod.ncm.dto.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Orchestrates login, profile loading, and playlist fetching.
 * Non-blocking: all network calls run on background threads.
 */
public class NCMPlayer {

    private static final Logger LOG = LogManager.getLogger(NCMPlayer.class);

    // ---- state ----
    public volatile boolean loading;
    public volatile String  statusMessage = "";
    public volatile String  errorMessage;
    public volatile long    loadingPlaylistId = -1;

    public User       profile;
    public AudioPlayer audioPlayer = new AudioPlayer();
    public volatile Music currentlyPlaying;
    public volatile int    playingIndex = -1;
    public List<PlayList> playLists    = Collections.synchronizedList(new ArrayList<>());
    public List<Music>    currentSongs = Collections.synchronizedList(new ArrayList<>());
    public List<Long>     likedSongIds = Collections.synchronizedList(new ArrayList<>());
    public PlayList  selectedPlaylist;

    // ---- singleton ----
    private static final NCMPlayer INSTANCE = new NCMPlayer();
    public static NCMPlayer getInstance() { return INSTANCE; }

    // ==================== User data ====================

    public void loadUserData() {
        if (!Config.LOGGED_IN) return;
        loading = true;
        statusMessage = "加载用户信息...";
        errorMessage = null;

        new Thread(() -> {
            try {
                profile = CloudMusicAPI.loginStatus();
                if (profile == null) {
                    if (Config.LOGGED_IN) {
                        // Cookie might be expired (loginStatus handles logout internally)
                        // or this is a transient network error — keep cookie, show warning
                        errorMessage = "加载用户信息失败，请检查网络";
                    } else {
                        errorMessage = "登录已过期，请重新扫码";
                    }
                    loading = false;
                    return;
                }
                LOG.info("Logged in as " + profile.name + " (" + profile.id + ")");

                statusMessage = "加载歌单...";
                playLists.clear();
                int page = 0;
                while (true) {
                    List<PlayList> pageList = CloudMusicAPI.userPlaylist(profile.id, 30, page * 30);
                    if (pageList.isEmpty()) break;
                    playLists.addAll(pageList);
                    page++;
                }
                LOG.info("Loaded " + playLists.size() + " playlists");

                statusMessage = "加载喜欢列表...";
                likedSongIds = CloudMusicAPI.likeList(profile.id);
                LOG.info("Loaded " + likedSongIds.size() + " liked songs");

                statusMessage = "加载完成";
            } catch (Exception e) {
                LOG.error("loadUserData error", e);
                errorMessage = "加载失败: " + e.getMessage();
            } finally {
                loading = false;
            }
        }, "NCM-Loader").start();
    }

    // ==================== Playlist songs ====================

    /**
     * Load songs for a playlist. Non-blocking.
     * If a different playlist is already loading, it gets cancelled and replaced.
     * If the playlist was already loaded, switches to it immediately.
     */
    public void loadPlaylistSongs(PlayList pl) {
        // Already loaded this one → switch immediately
        if (pl.songsLoaded) {
            switchTo(pl);
            return;
        }

        // Cancel any in-flight load for a different playlist
        loadingPlaylistId = pl.id;
        selectedPlaylist = pl;
        errorMessage = null;
        statusMessage = "加载中: " + pl.name + " ...";

        new Thread(() -> {
            long myId = pl.id;
            // Clear and switch immediately — songs will populate lazily
            synchronized (pl.songs) { pl.songs.clear(); }
            switchTo(pl);

            CloudMusicAPI.playlistTrackAllLazy(pl.id, new CloudMusicAPI.SongBatchCallback() {
                public void onBatch(List<Music> batch) {
                    if (loadingPlaylistId != myId) return;
                    synchronized (pl.songs) { pl.songs.addAll(batch); }
                    statusMessage = pl.name + " · " + pl.songs.size() + " 首 (加载中...)";
                }
                public void onDone(int total) {
                    if (loadingPlaylistId != myId) return;
                    pl.songsLoaded = true;
                    statusMessage = pl.name + " · " + pl.songs.size() + " 首";
                    loadingPlaylistId = -1;
                }
                public void onError(String msg) {
                    if (loadingPlaylistId == myId) {
                        errorMessage = "加载失败: " + msg;
                        loadingPlaylistId = -1;
                    }
                }
            });
        }, "NCM-SongLoader-" + pl.id).start();
    }

    private void switchTo(PlayList pl) {
        selectedPlaylist = pl;
        synchronized (pl.songs) {
            currentSongs = pl.songs;
        }
    }

    /** Play a song by index. Sets play state immediately; auto-skips if unplayable. */
    public void playSong(int index) {
        if (currentSongs.isEmpty() || index < 0 || index >= currentSongs.size()) return;
        Music song = currentSongs.get(index);
        currentlyPlaying = song;
        playingIndex = index;
        statusMessage = "播放: " + song.name;
        // Force play state immediately — button shows "||" right away
        audioPlayer.prepareToPlay();
        new Thread(() -> {
            CloudMusicAPI.SongUrlInfo info = CloudMusicAPI.songUrl(song.id);
            if (info != null && info.url != null && !info.url.isEmpty()) {
                audioPlayer.play(info.url, info.type, song.id);
            } else {
                errorMessage = "无版权: " + song.name;
                currentlyPlaying = null;
                playingIndex = -1;
                audioPlayer.stop();
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                playSong(0);
            }
        }, "NCM-Play").start();
    }

    public void togglePlayPause() {
        if (audioPlayer.isPlaying()) {
            audioPlayer.pause();
        } else if (audioPlayer.isPausing()) {
            audioPlayer.unpause();
        } else if (currentlyPlaying != null) {
            playSong(playingIndex);
        }
    }

    public void prevSong() {
        if (currentSongs.isEmpty()) return;
        int idx = playingIndex - 1;
        if (idx < 0) idx = currentSongs.size() - 1;
        playSong(idx);
    }

    public void nextSong() {
        if (currentSongs.isEmpty()) return;
        int idx = playingIndex + 1;
        if (idx >= currentSongs.size()) idx = 0;
        playSong(idx);
    }

    public float volume = 0.5f;

    public void setVolume(float v) {
        volume = Math.max(0, Math.min(1, v));
        audioPlayer.setVolume(volume);
    }

    public void adjustVolume(float delta) {
        setVolume(volume + delta);
    }

    // ==================== Shuffle state ====================

    private final List<Integer> shuffledOrder = new ArrayList<>();
    private int shufflePos;

    private void buildShuffleOrder() {
        shuffledOrder.clear();
        int n = currentSongs.size();
        if (n == 0) return;
        for (int i = 0; i < n; i++) shuffledOrder.add(i);
        // Fisher-Yates shuffle
        java.util.Random rng = new java.util.Random();
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = shuffledOrder.get(i);
            shuffledOrder.set(i, shuffledOrder.get(j));
            shuffledOrder.set(j, tmp);
        }
        // Start from current song
        shufflePos = shuffledOrder.indexOf(playingIndex);
        if (shufflePos < 0) shufflePos = 0;
    }

    private void shuffleNextSong() {
        if (currentSongs.isEmpty()) return;
        if (shuffledOrder.size() != currentSongs.size()) {
            buildShuffleOrder();
        }
        shufflePos = (shufflePos + 1) % shuffledOrder.size();
        playSong(shuffledOrder.get(shufflePos));
    }

    // ==================== Play mode ====================

    /** Cycle: 1→2→3→1 (sequential → shuffle → repeat-one) */
    public int cyclePlayMode() {
        audioPlayer.playMode = (audioPlayer.playMode % 3) + 1;
        if (audioPlayer.playMode == 2) buildShuffleOrder();
        return audioPlayer.playMode;
    }

    public String getPlayModeIcon() {
        switch (audioPlayer.playMode) {
            case 2: return "⇋";  // shuffle
            case 3: return "⟳";  // repeat one
            default: return "»"; // sequential
        }
    }

    public void checkAutoNext() {
        if (audioPlayer.playNextOnFinish && audioPlayer.playMode <= 2) {
            audioPlayer.playNextOnFinish = false;
            // Only auto-advance if the player is not already playing (user may have restarted manually)
            if (!audioPlayer.isPlaying() && !audioPlayer.isPausing()) {
                if (audioPlayer.playMode == 2) {
                    shuffleNextSong();
                } else {
                    nextSong();
                }
            }
        }
    }

    /** Seek to a percentage (0-1) of the current song. */
    public void seekTo(float percent) {
        if (currentlyPlaying == null || audioPlayer == null) return;
        percent = Math.max(0, Math.min(1, percent));
        audioPlayer.seek(percent);
    }
}
