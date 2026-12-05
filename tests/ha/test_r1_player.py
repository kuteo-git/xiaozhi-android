"""The R1 player as Home Assistant sees it, against a fake of the app's /api/mp3 endpoints."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
from urllib.parse import parse_qs, urlparse

import pytest

from homeassistant.setup import async_setup_component

from custom_components.r1_player import media_player as r1

ENTITY = "media_player.r1_direct"


class FakeR1:
    """The app's player: records what it was asked, answers /state from `state`."""

    def __init__(self):
        self.state = {"state": "stopped", "position_s": 0, "duration_s": 0, "title": "", "volume": 50}
        self.requests = []
        self.push_answers = []
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _answer(self, body):
                data = body.encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                url = urlparse(self.path)
                fake.requests.append(("GET", url.path, parse_qs(url.query), b""))
                if url.path == "/api/mp3/state":
                    self._answer(json.dumps(fake.state))
                else:
                    self._answer('{"ok":true}')

            def do_POST(self):
                url = urlparse(self.path)
                body = self.rfile.read(int(self.headers["Content-Length"]))
                fake.requests.append(("POST", url.path, parse_qs(url.query), body))
                self._answer(fake.push_answers.pop(0) if fake.push_answers else '{"ok":true}')

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def asked(self, path):
        return [r for r in self.requests if r[1] == "/api/mp3/" + path]


@pytest.fixture(autouse=True)
def auto_enable_custom_integrations(enable_custom_integrations):
    yield


@pytest.fixture
def speaker(monkeypatch, socket_enabled):
    fake = FakeR1()
    monkeypatch.setattr(r1, "APP_PORT", fake.port)
    yield fake
    fake.server.shutdown()


async def _setup(hass):
    assert await async_setup_component(hass, "media_player", {
        "media_player": [{"platform": "r1_player", "name": "R1 Direct", "host": "127.0.0.1"}]})
    await hass.async_block_till_done()


async def _call(hass, service, **data):
    await hass.services.async_call("media_player", service, {"entity_id": ENTITY, **data}, blocking=True)


async def test_the_players_state_is_has_state(hass, speaker):
    speaker.state = {"state": "playing", "position_s": 12, "duration_s": 200, "title": "Bolero", "volume": 40}
    await _setup(hass)
    state = hass.states.get(ENTITY)
    assert state.state == "playing"
    assert state.attributes["volume_level"] == 0.4
    assert state.attributes["media_title"] == "Bolero"
    assert state.attributes["media_duration"] == 200


@pytest.mark.parametrize("app_state", ["ended", "stopped", "error"])
async def test_a_song_that_stopped_for_any_reason_is_idle(hass, speaker, app_state):
    speaker.state["state"] = app_state
    await _setup(hass)
    assert hass.states.get(ENTITY).state == "idle"


async def test_a_speaker_that_does_not_answer_is_unavailable(hass, speaker):
    speaker.server.shutdown()
    speaker.server.server_close()
    await _setup(hass)
    assert hass.states.get(ENTITY).state == "unavailable"


async def test_a_url_is_fetched_by_the_speaker(hass, speaker):
    await _setup(hass)
    await _call(hass, "play_media", media_content_id="http://music.lan/a.mp3", media_content_type="music")
    [(_, _, query, _)] = speaker.asked("play")
    assert query["url"] == ["http://music.lan/a.mp3"]


async def test_a_file_ha_serves_is_sent_to_the_speaker_until_it_takes_it(hass, speaker):
    clip = hass.config.path("www", "tts", "hello.mp3")
    await hass.async_add_executor_job(lambda: (__import__("os").makedirs(hass.config.path("www", "tts"), exist_ok=True),
                                               open(clip, "wb").write(b"ID3 audio")))
    speaker.push_answers = ['{"ok":false,"error":"short body"}']
    speaker.state["state"] = "playing"
    await _setup(hass)
    await _call(hass, "play_media", media_content_id="/local/tts/hello.mp3?v=3", media_content_type="music",
                announce=True)
    pushes = speaker.asked("push")
    assert len(pushes) == 2
    assert pushes[-1][3] == b"ID3 audio"
    assert speaker.asked("play") == []


async def test_volume_is_the_players_own_percent(hass, speaker):
    await _setup(hass)
    await _call(hass, "volume_set", volume_level=0.15)
    [(_, _, query, _)] = speaker.asked("volume")
    assert query["level"] == ["15"]


async def test_seek_and_pause_reach_the_player(hass, speaker):
    await _setup(hass)
    await _call(hass, "media_seek", seek_position=42.7)
    await _call(hass, "media_pause")
    assert speaker.asked("seek")[0][2]["position_s"] == ["42"]
    assert len(speaker.asked("pause")) == 1
