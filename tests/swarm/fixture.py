"""Create two redistributable, piece-aligned episodes for the loopback peer test."""
from hashlib import sha1
from pathlib import Path


def bencode(value):
    if isinstance(value, int):
        return b"i" + str(value).encode() + b"e"
    if isinstance(value, bytes):
        return str(len(value)).encode() + b":" + value
    if isinstance(value, list):
        return b"l" + b"".join(bencode(item) for item in value) + b"e"
    pairs = (bencode(key) + bencode(item) for key, item in sorted(value.items()))
    return b"d" + b"".join(pairs) + b"e"


season = Path("swarm/seed/Season")
season.mkdir(parents=True, exist_ok=True)
piece_size = 16_384
hashes = bytearray()
files = []
for filename, pattern in [
    ("episode1.bin", bytes(range(256))),
    ("episode2.bin", bytes(reversed(range(256)))),
]:
    data = pattern * 256
    (season / filename).write_bytes(data)
    for offset in range(0, len(data), piece_size):
        hashes.extend(sha1(data[offset:offset + piece_size]).digest())
    files.append({b"length": len(data), b"path": [filename.encode()]})

metadata = {
    b"name": b"Season",
    b"piece length": piece_size,
    b"pieces": bytes(hashes),
    b"files": files,
}
Path("swarm/foo.torrent").write_bytes(bencode({b"info": metadata}))
