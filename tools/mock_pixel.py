#!/usr/bin/env python3
"""Zero-dependency mock Pixel WebSocket server for testing PixMickey Mac helper.

Implements RFC 6455 text frames on port 8765 and simulates PixMickey protocol
messages (`status`, streaming `partial`s, `commit`, and optional `error`).
"""

import argparse
import asyncio
import base64
import hashlib
import json
import struct
import sys
from typing import Optional

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

SAMPLE_PHRASES = [
    (
        "refactor the scroll rail component in astro so the section menu reads from the case sections json",
        "Refactor the ScrollRail component in Astro so the section menu reads from the case-sections JSON.",
    ),
    (
        "add a left sidebar to the case study no wait remove the sidebar and center a seven hundred fifty pixel column",
        "Remove the sidebar and center a 750-pixel column.",
    ),
    (
        "look at the project layout file find where the bleed bands are set and explain why the nav bar jumps",
        "Look at the ProjectLayout file, find where the bleed bands are set, and explain why the nav bar jumps.",
    ),
]


def encode_ws_text(payload: str) -> bytes:
    data = payload.encode("utf-8")
    length = len(data)
    header = bytearray([0x81])  # FIN + text frame
    if length < 126:
        header.append(length)
    elif length < 65536:
        header.append(126)
        header.extend(struct.pack("!H", length))
    else:
        header.append(127)
        header.extend(struct.pack("!Q", length))
    return bytes(header) + data


async def read_ws_frame(reader: asyncio.StreamReader) -> Optional[tuple[int, bytes]]:
    try:
        b1, b2 = await reader.readexactly(2)
    except asyncio.IncompleteReadError:
        return None
    opcode = b1 & 0x0F
    masked = (b2 & 0x80) != 0
    length = b2 & 0x7F
    if length == 126:
        (length,) = struct.unpack("!H", await reader.readexactly(2))
    elif length == 127:
        (length,) = struct.unpack("!Q", await reader.readexactly(8))
    mask_key = await reader.readexactly(4) if masked else b""
    payload = bytearray(await reader.readexactly(length))
    if masked:
        for i in range(length):
            payload[i] ^= mask_key[i % 4]
    return opcode, bytes(payload)


class MockPixelSession:
    def __init__(self, writer: asyncio.StreamWriter):
        self.writer = writer
        self.mode = "hybrid"
        self.polish = False
        self.active_task: Optional[asyncio.Task] = None
        self.active_id: Optional[str] = None
        self.seq = 0
        self.phrase_idx = 0
        self.stop_event = asyncio.Event()

    async def send(self, obj: dict):
        text = json.dumps(obj)
        print(f"-> Mac: {text}", flush=True)
        self.writer.write(encode_ws_text(text))
        await self.writer.drain()

    async def handle_message(self, raw: str):
        print(f"<- Mac: {raw}", flush=True)
        msg = json.loads(raw)
        mtype = msg.get("type")

        if mtype == "config":
            self.mode = msg.get("mode", self.mode)
            self.polish = msg.get("polish", self.polish)
            await self.send({"type": "status", "state": "ready", "mode": self.mode})

        elif mtype == "start":
            if self.active_task and not self.active_task.done():
                self.active_task.cancel()
            self.active_id = msg.get("id", "unknown")
            self.mode = msg.get("mode", self.mode)
            self.polish = msg.get("polish", self.polish)
            self.seq = 0
            self.stop_event.clear()
            self.active_task = asyncio.create_task(self.run_dictation(self.active_id))

        elif mtype == "stop":
            if msg.get("id") == self.active_id:
                self.stop_event.set()

    async def run_dictation(self, session_id: str):
        live_text, final_text = SAMPLE_PHRASES[self.phrase_idx % len(SAMPLE_PHRASES)]
        self.phrase_idx += 1
        words = live_text.split()

        await self.send({"type": "status", "state": "listening", "mode": self.mode})

        spoken = []
        for w in words:
            if self.stop_event.is_set():
                break
            spoken.append(w)
            if self.mode in ("hybrid", "mlkit"):
                self.seq += 1
                await self.send({
                    "type": "partial",
                    "id": session_id,
                    "seq": self.seq,
                    "text": " ".join(spoken),
                })
            try:
                await asyncio.wait_for(self.stop_event.wait(), timeout=0.14)
            except asyncio.TimeoutError:
                pass

        # Wait for stop if words finished before key release
        if not self.stop_event.is_set():
            await self.stop_event.wait()

        await self.send({"type": "status", "state": "finalizing", "mode": self.mode})
        await asyncio.sleep(0.18)

        source = "mlkit" if self.mode == "mlkit" else "parakeet"
        committed = " ".join(spoken) if (self.mode == "mlkit" and spoken) else final_text
        self.seq += 1
        await self.send({
            "type": "commit",
            "id": session_id,
            "seq": self.seq,
            "text": committed,
            "source": source,
        })
        await self.send({"type": "status", "state": "idle", "mode": self.mode})


async def handle_client(reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
    peer = writer.get_extra_info("peername")
    try:
        header_bytes = await reader.readuntil(b"\r\n\r\n")
    except Exception:
        writer.close()
        return

    headers = {}
    for line in header_bytes.decode("utf-8", errors="ignore").split("\r\n")[1:]:
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip().lower()] = v.strip()

    key = headers.get("sec-websocket-key")
    if not key:
        writer.write(b"HTTP/1.1 400 Bad Request\r\n\r\n")
        await writer.drain()
        writer.close()
        return

    accept = base64.b64encode(hashlib.sha1((key + WS_GUID).encode("utf-8")).digest()).decode("ascii")
    resp = (
        "HTTP/1.1 101 Switching Protocols\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
    )
    writer.write(resp.encode("ascii"))
    await writer.drain()
    print(f"Client connected: {peer}", flush=True)

    session = MockPixelSession(writer)
    await session.send({"type": "status", "state": "ready", "mode": session.mode})

    try:
        while True:
            frame = await read_ws_frame(reader)
            if frame is None:
                break
            opcode, payload = frame
            if opcode == 0x8:  # close
                break
            elif opcode == 0x9:  # ping
                writer.write(b"\x8A\x00")
                await writer.drain()
            elif opcode == 0x1:  # text
                await session.handle_message(payload.decode("utf-8"))
    except Exception as exc:
        print(f"Client error ({peer}): {exc}", file=sys.stderr, flush=True)
    finally:
        if session.active_task and not session.active_task.done():
            session.active_task.cancel()
        writer.close()
        print(f"Client disconnected: {peer}", flush=True)


async def main():
    parser = argparse.ArgumentParser(description="Mock Pixel WebSocket server for PixMickey")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()

    server = await asyncio.start_server(handle_client, args.host, args.port)
    print(f"Mock Pixel WebSocket server listening on ws://{args.host}:{args.port}", flush=True)
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
