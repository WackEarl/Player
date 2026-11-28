# Just Player test clips

Synthetic videos for manual tests (no real content). Each clip is 120 seconds, H.264 and AAC, 1280x720, with the file name and a timecode overlay.

Layout (copy onto the device as `/sdcard/Movies/`):

- `a.mp4` (red) and `a.srt`
- `b.mp4` (green)
- `c.mp4` (blue)
- `Serie/c.mp4` (same as `c.mp4`)
- `Serie/d.mp4` (orange)

Verify:

    sha256sum -c SHA256SUMS
