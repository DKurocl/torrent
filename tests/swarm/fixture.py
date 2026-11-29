from pathlib import Path
from hashlib import sha1
def encode(x):
    if isinstance(x, int): return b'i'+str(x).encode()+b'e'
    if isinstance(x, bytes): return str(len(x)).encode()+b':'+x
    if isinstance(x,list): return b'l'+b''.join(map(encode,x))+b'e'
    return b'd'+b''.join(encode(k)+encode(v) for k,v in sorted(x.items()))+b'e'
root=Path('swarm/seed/Season')
root.mkdir(parents=True,exist_ok=True)
pieces=b''; files=[]
for i, name in enumerate(['episode1.bin','episode2.bin']):
    data=bytes(range(256))*256 if i==0 else bytes(reversed(range(256)))*256
    (root/name).write_bytes(data)
    pieces+=b''.join(sha1(data[j:j+16384]).digest() for j in range(0,len(data),16384))
    files.append({b'length':len(data),b'path':[name.encode()]})
Path('swarm/foo.torrent').write_bytes(encode({b'info':{b'name':b'Season',b'piece length':16384,b'pieces':pieces,b'files':files}}))
