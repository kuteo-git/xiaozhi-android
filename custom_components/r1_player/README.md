# R1 Player (Home Assistant)

A `media_player` for the mp3 player built into this app. Home Assistant controls it over the app's
HTTP API on port 8088 (`/api/mp3/*`), so announcements, TTS and music play on the R1 without its
DLNA renderer. That renderer crashes, changes port, and refuses control (`UPnPError 501`) once HA's
polling fills its connection pool.

The app's player is a plain `android.media.MediaPlayer`. It plays alongside the voice assistant and
has its own volume, separate from the system's music volume.

## Install

1. In HACS, add this repository as a custom repository of type Integration and download R1 Player.
   Without HACS, copy `custom_components/r1_player` to `/config/custom_components/`.
2. Add the speaker to `configuration.yaml`, with the R1's address:

   ```yaml
   media_player:
     - platform: r1_player
       name: R1 Direct
       host: 192.168.1.50
   ```

3. Restart Home Assistant. The entity is `media_player.r1_direct`.

## What it does

- Play, pause, stop, seek, volume and `play_media`, announcements included (`announce: true`).
- A file Home Assistant serves (`/local/...`, for example a TTS clip) is read by Home Assistant and
  sent to the speaker (`POST /api/mp3/push`), which plays it from its own storage. It retries while
  the file is still being written. Any other URL is fetched by the speaker itself.
- A server-relative media id is completed with Home Assistant's internal URL: the speaker is on the
  LAN and cannot reach an external one.
- The player's `ended`, `stopped` and `error` are HA's `idle`, so a queue driver such as
  [HA Youtube](https://github.com/kuteo-git/HA-Youtube) moves to the next song when one ends.
- HA asks for the state every 3 seconds.

## The app's endpoints

| Request | Does |
|---|---|
| `GET /api/mp3/play?url=<url>&title=<title>` | streams the URL and plays it |
| `POST /api/mp3/push?title=<title>` | plays the request body (the audio file) |
| `GET /api/mp3/pause`, `resume`, `stop` | |
| `GET /api/mp3/seek?position_s=<n>` | |
| `GET /api/mp3/volume?level=<0-100>` | the speaker's volume, the same one the panel and the knob set |
| `GET /api/mp3/state` | `{state, position_s, duration_s, url, title, volume}` (`volume` is the speaker's), state one of `playing`, `paused`, `buffering`, `stopped`, `ended`, `error` |

## Tests

From the repository root, with a Python that has `pytest-homeassistant-custom-component`:

```sh
python -m pytest
```
