"""
Packs the MODNet portrait-matting network (ONNX conversion "Xenova/modnet" on Hugging Face, onnx/model.onnx,
Apache-2.0, original by Ke et al., https://github.com/ZHKKKe/MODNet) into Auvalys's compact asset format ".aumn".

The weights of every Conv/MatMul tensor with 256 or more values are stored as a 6-bit palette per tensor after scaling
each output channel by its largest absolute value. Everything else (graph, small tensors) is kept byte for byte. The app
rebuilds a normal float32 ONNX file from it on first use (feature/poster/cutout/ModelUnpacker.kt), with the same layout
as the original, so ONNX Runtime loads it like the original model.

usage: python -I pack_modnet.py <model.onnx> <out.aumn> [test.jpg]
Format (little endian):
  "AUMN", u32 version=1, u32 original size, u32 tensor count,
  per tensor: u32 offset, u32 value count, u32 channels, u8 bits, u16 palette size, f32[palette], f32[channels],
              packed indices (LSB first, ceil(count*bits/8) bytes),
  u32 skeleton size, skeleton bytes (the original file with the packed ranges cut out).
"""
import struct
import sys

import numpy as np
import onnx
from onnx import numpy_helper

BITS = 6


def kmeans1d(v, k, iters=20):
    init = np.concatenate([np.quantile(v, np.linspace(0, 1, k // 2)), np.linspace(v.min(), v.max(), k - k // 2)])
    c = np.unique(init)
    for _ in range(iters):
        edges = (c[1:] + c[:-1]) / 2
        idx = np.searchsorted(edges, v)
        sums = np.bincount(idx, weights=v, minlength=len(c))
        cnt = np.bincount(idx, minlength=len(c))
        c = np.where(cnt > 0, sums / np.maximum(cnt, 1), c)
        c = np.unique(c)
    edges = (c[1:] + c[:-1]) / 2
    return c.astype(np.float32), np.searchsorted(edges, v)


def pack_bits(idx, bits):
    out = bytearray((len(idx) * bits + 7) // 8)
    acc = 0
    nacc = 0
    pos = 0
    for i in idx.tolist():
        acc |= i << nacc
        nacc += bits
        while nacc >= 8:
            out[pos] = acc & 0xFF
            pos += 1
            acc >>= 8
            nacc -= 8
    if nacc > 0:
        out[pos] = acc & 0xFF
    return bytes(out)


def unpack(data):
    """The same decoding the app does, used to check the file."""
    assert data[:4] == b"AUMN"
    version, total, n = struct.unpack_from("<III", data, 4)
    assert version == 1
    p = 16
    tensors = []
    for _ in range(n):
        off, count, ch, bits, k = struct.unpack_from("<IIIBH", data, p)
        p += 15
        pal = np.frombuffer(data, np.float32, k, p)
        p += 4 * k
        sc = np.frombuffer(data, np.float32, ch, p)
        p += 4 * ch
        nb = (count * bits + 7) // 8
        raw = np.frombuffer(data, np.uint8, nb, p)
        p += nb
        bitsarr = np.unpackbits(raw, bitorder="little")[: count * bits].reshape(count, bits)
        idx = (bitsarr * (1 << np.arange(bits))).sum(axis=1)
        per = count // ch
        vals = pal[idx] * np.repeat(sc, per)
        tensors.append((off, vals.astype("<f4").tobytes()))
    (skel_len,) = struct.unpack_from("<I", data, p)
    p += 4
    skel = data[p : p + skel_len]
    out = bytearray(total)
    src = 0
    dst = 0
    for off, raw in tensors:
        take = off - dst
        out[dst:off] = skel[src : src + take]
        src += take
        out[off : off + len(raw)] = raw
        dst = off + len(raw)
    out[dst:] = skel[src:]
    assert src + (total - dst) == len(skel)
    return bytes(out)


def main():
    src, dst = sys.argv[1], sys.argv[2]
    data = open(src, "rb").read()
    model = onnx.load_from_string(data)
    weight_names = {n.input[1] for n in model.graph.node if n.op_type in ("Conv", "MatMul") and len(n.input) > 1}
    entries = []
    for init in model.graph.initializer:
        count = int(np.prod(init.dims))
        if init.name not in weight_names or count < 256 or init.data_type != onnx.TensorProto.FLOAT:
            continue
        assert init.raw_data, init.name
        off = data.find(init.raw_data)
        assert off >= 0 and data.find(init.raw_data, off + 1) < 0, init.name
        a = numpy_helper.to_array(init).astype(np.float32)
        ch = a.shape[0] if a.ndim == 4 else 1
        a2 = a.reshape(ch, -1)
        sc = np.abs(a2).max(axis=1)
        sc[sc == 0] = 1
        pal, idx = kmeans1d((a2 / sc[:, None]).ravel().astype(np.float64), 1 << BITS)
        entries.append((off, count, ch, pal, sc.astype(np.float32), idx))
    entries.sort(key=lambda e: e[0])
    out = bytearray(b"AUMN")
    out += struct.pack("<III", 1, len(data), len(entries))
    skel = bytearray()
    pos = 0
    for off, count, ch, pal, sc, idx in entries:
        out += struct.pack("<IIIBH", off, count, ch, BITS, len(pal))
        out += pal.astype("<f4").tobytes()
        out += sc.astype("<f4").tobytes()
        out += pack_bits(idx, BITS)
        skel += data[pos:off]
        pos = off + count * 4
    skel += data[pos:]
    out += struct.pack("<I", len(skel)) + skel
    open(dst, "wb").write(out)
    print("packed %d tensors, %d -> %d bytes" % (len(entries), len(data), len(out)))

    rebuilt = unpack(bytes(out))
    assert len(rebuilt) == len(data)
    onnx.checker.check_model(onnx.load_from_string(rebuilt))
    if len(sys.argv) > 3:
        import onnxruntime as ort
        from PIL import Image

        img = Image.open(sys.argv[3]).convert("RGB")
        w, h = img.size
        s = 384 / min(w, h)
        nw, nh = int(round(w * s / 32)) * 32, int(round(h * s / 32)) * 32
        x = ((np.asarray(img.resize((nw, nh), Image.BILINEAR), np.float32) / 255 - 0.5) / 0.5).transpose(2, 0, 1)[None]
        ref = ort.InferenceSession(data, providers=["CPUExecutionProvider"]).run(None, {"input": x})[0]
        got = ort.InferenceSession(rebuilt, providers=["CPUExecutionProvider"]).run(None, {"input": x})[0]
        print("mean difference to the original network: %.5f" % np.abs(ref - got).mean())


if __name__ == "__main__":
    main()
