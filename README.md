# CloudMusic - Minecraft Forge 1.8.9 Mod
# NetEase Cloud Music player integrated into Minecraft

## Features

- QR code / Cookie login to NetEase Cloud Music
- Browse and play your playlists and liked songs
- MP3 and FLAC playback support
- Music info HUD overlay (cover, song name, progress bar)
- Desktop lyrics widget
- Play modes: sequential, shuffle, repeat-one
- Volume control with MASTER_GAIN hardware integration
- Cover image disk caching
- Edit mode (Right Ctrl): drag to reposition overlays, scroll to resize
- Auto-save position and size to config
- Song right-click context menu (re-download)
- Search songs in playlist

## Build

```bash
./gradlew build fatJar
```

Output: `build/libs/cloudmusic-1.0-all.jar`

## Controls

| Key | Action |
|-----|--------|
| N | Open music player |
| Right Ctrl | Toggle overlay edit mode |

## License

MIT
