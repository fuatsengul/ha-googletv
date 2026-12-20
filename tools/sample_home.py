"""Loopback-only test harness for TV builds. Never enter real credentials."""

import asyncio
import os
import time

from aiohttp import web
from aiortc import (
    RTCConfiguration,
    RTCPeerConnection,
    RTCSessionDescription,
    VideoStreamTrack,
)
from av import CodecContext, VideoFrame


class TestTrack(VideoStreamTrack):
    async def recv(self):
        pts, t = await self.next_timestamp()
        f = VideoFrame(width=640, height=360, format="yuv420p")
        for i, p in enumerate(f.planes):
            p.update(
                bytes([(pts // 900 + 30) % 220 + 16 if i == 0 else [0, 80, 170][i]])
                * p.buffer_size
            )
        f.pts, f.time_base = pts, t
        return f


service_delay = float(os.environ.get("SAMPLE_LIGHT_DELAY", "0"))
stream_delay = float(os.environ.get("SAMPLE_STREAM_DELAY", "0"))
app = web.Application()


def state(id, name, value, **kw):
    return {
        "entity_id": id,
        "state": value,
        "attributes": dict(friendly_name=name, **kw),
    }


def compressed(s):
    """The subscribe_entities form of a state, as Home Assistant sends it."""
    return {"s": s["state"], "a": s["attributes"], "c": "", "lc": time.time()}


states = [
    state("camera.check", "Studio", "idle"),
    state("camera.garden", "Garden", "idle"),
    state("camera.door", "Porch", "idle"),
    state(
        "light.test",
        "Pendant",
        "on",
        brightness=191,
        supported_color_modes=["brightness"],
    ),
    state("weather.home", "Forecast", "cloudy", temperature=18, temperature_unit="°C"),
    state("switch.desk", "Desk fan", "off"),
]
states.extend(
    state(
        "sensor.s" + str(n),
        "Room " + str(n),
        "21",
        unit_of_measurement="°C",
        device_class="temperature",
    )
    for n in range(90)
)


async def auth(r):
    path = r.path
    if path.endswith("/login_flow"):
        return web.json_response({"type": "form", "flow_id": "fake"})
    if path.endswith("/fake"):
        return web.json_response({"type": "create_entry", "result": "ok"})
    return web.json_response(
        {"refresh_token": "local-test", "access_token": "local-access"}
    )


async def ws(r):
    w = web.WebSocketResponse()
    await w.prepare(r)
    print("socket opened", flush=True)
    await w.send_json({"type": "auth_required"})
    pcs = {}
    sub = None
    dimmed = {}

    async def offer(i, sdp, pc):
        await asyncio.sleep(stream_delay)
        if w.closed or i not in pcs:
            return
        await w.send_json(
            {
                "id": i,
                "type": "event",
                "event": {"type": "session", "session_id": str(i)},
            }
        )
        await pc.setRemoteDescription(RTCSessionDescription(sdp=sdp, type="offer"))
        pc.addTrack(TestTrack())
        answer = await pc.createAnswer()
        await pc.setLocalDescription(answer)
        await w.send_json(
            {
                "id": i,
                "type": "event",
                "event": {"type": "answer", "answer": pc.localDescription.sdp},
            }
        )
        print("offered", i, flush=True)

    try:
        async for raw in w:
            m = raw.json()
            k = m["type"]
            i = m.get("id")
            result = None
            if k == "auth":
                await w.send_json({"type": "auth_ok"})
                continue
            if k == "get_states":
                result = states
            if k.endswith("registry/list"):
                result = []
            if k == "camera/capabilities":
                result = {"frontend_stream_types": ["web_rtc"]}
            if k == "subscribe_entities":
                sub = i
            if k == "call_service":
                await asyncio.sleep(service_delay)
                thing = next(
                    s for s in states if s["entity_id"] == m["target"]["entity_id"]
                )
                key = thing["entity_id"]
                attributes = thing["attributes"]
                thing["state"] = m["service"][5:]
                added = {"s": thing["state"], "lc": time.time()}
                diff = {"+": added}
                # Mirror a real light: brightness disappears while off and returns on.
                if thing["state"] == "off" and "brightness" in attributes:
                    dimmed[key] = attributes.pop("brightness")
                    diff["-"] = {"a": ["brightness"]}
                elif "brightness_pct" in m["service_data"]:
                    attributes["brightness"] = round(
                        m["service_data"]["brightness_pct"] * 2.55
                    )
                    added["a"] = {"brightness": attributes["brightness"]}
                elif thing["state"] == "on" and key in dimmed:
                    attributes["brightness"] = dimmed.pop(key)
                    added["a"] = {"brightness": attributes["brightness"]}
                print("action", key, thing["state"], m["service_data"], flush=True)
                if sub is not None:
                    await w.send_json(
                        {"id": sub, "type": "event", "event": {"c": {key: diff}}}
                    )
            if k == "unsubscribe_events" and m["subscription"] in pcs:
                await pcs.pop(m["subscription"]).close()
            await w.send_json(
                {"id": i, "type": "result", "success": True, "result": result}
            )
            if k == "subscribe_entities":
                await w.send_json(
                    {
                        "id": i,
                        "type": "event",
                        "event": {"a": {s["entity_id"]: compressed(s) for s in states}},
                    }
                )
            if k == "camera/webrtc/offer":
                pc = RTCPeerConnection(RTCConfiguration(iceServers=[]))
                pcs[i] = pc

                @pc.on("connectionstatechange")
                async def on_state(pc=pc):
                    print("rtc", pc.connectionState, flush=True)

                asyncio.create_task(offer(i, m["offer"], pc))
    finally:
        print("socket closed", flush=True)
        for pc in pcs.values():
            await pc.close()
    return w


async def snapshot(request):
    if not stream_delay:
        raise web.HTTPNotFound()
    track = TestTrack()
    try:
        frame = await track.recv()
        encoder = CodecContext.create("mjpeg", "w")
        encoder.width, encoder.height = frame.width, frame.height
        encoder.pix_fmt = "yuvj420p"
        encoder.time_base = frame.time_base
        data = bytes(encoder.encode(frame.reformat(format=encoder.pix_fmt))[0])
        return web.Response(body=data, content_type="image/jpeg")
    finally:
        track.stop()


app.router.add_get("/api/camera_proxy/{camera}", snapshot)
app.router.add_route("*", "/auth/{p:.*}", auth)
app.router.add_get("/api/websocket", ws)
app.router.add_get("/api/", lambda request: web.json_response({}))
web.run_app(app, host="127.0.0.1", port=39152, shutdown_timeout=0.2)
