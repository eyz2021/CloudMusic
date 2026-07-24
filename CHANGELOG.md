# Changelog

## v1.1

### New Features
- **Daily Recommendations**: "每日推荐" entry in sidebar, fetches daily personalized songs from NetEase API
- **Like Songs**: Heart button on daily recommendation cards to like/unlike songs
- **Play Modes**: Sequential / Shuffle / Repeat-One cycling via button (» / ⇋ / ⟳)
- **Desktop Lyrics Widget**: Real-time lyrics overlay with shadow, bold, and color config options
- **Image Disk Cache**: Cached cover images to `ImageCache/` for instant loading
- **Lazy Playlist Loading**: Songs appear incrementally as API batches arrive
- **Overlay Editor**: Right Ctrl to enter edit mode, drag to reposition overlays, scroll to resize
- **Config GUI**: In-game settings for toast, lyrics shadow/bold/color, GUI scale

### Improvements
- FLAC playback via built-in jflac decoder (no external dependency)
- MP3 playback rewritten to use `SourceDataLine` for volume control
- Hardware audio position tracking — stays accurate under chunk-loading lag
- Download retry on failure, partial file cleanup
- Snapshot-based list iteration to prevent `ConcurrentModificationException`
- Volume maps to full MASTER_GAIN range (0–100% = -80dB to +6dB)
- Login page redesigned with auto-clipboard cookie detection

### Bug Fixes
- Fix FLAC → MP3 misidentification due to case-sensitive extension check
- Fix playback thread race condition causing pause to restart from beginning
- Fix image cache corruption from partial writes (atomic temp file write)
- Fix sidebar header top padding in playlist list
- Fix song context menu click-through to underlying playlist entries
- Fix lyric parser not handling `\r\n` line endings and multi-tag lines
