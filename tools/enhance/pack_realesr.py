"""
Packs the Real-ESRGAN "realesr-general-x4v3" super-resolution network (SRVGGNetCompact: 34 convolutions of 3 x 3 with
PReLU, pixel shuffle x4 and the input added back nearest-upscaled; Xintao Wang et al., BSD-3-Clause,
https://github.com/xinntao/Real-ESRGAN, weights from its release v0.2.5.0) into Auvalys's compact asset format
".aumn" (the same format as the cut-out network, see tools/modnet/pack_modnet.py), for the poster's HD enhance.

The released .pth (a PyTorch zip) is read WITHOUT PyTorch: a restricted unpickler only accepts an ordered dict of
float32 tensors, nothing else can run. The network is written as a plain ONNX graph (opset 13; input "input" and output
"output", N x 3 x H x W, RGB 0..1), then every convolution weight is stored as an 8-bit palette per tensor after scaling
each output channel by its largest absolute value (6 bits changed the picture visibly: 35 dB against 49 dB at 8 bits).
The app rebuilds the float32 ONNX file from it on first use (feature/poster/enhance/SuperResolution.kt).

usage: python -I pack_realesr.py <realesr-general-x4v3.pth> <out.aumn> [test.png]
"""
import collections
import os
import pickle
import struct
import sys
import zipfile

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

sys.dont_write_bytecode = True  # no __pycache__ next to the cut-out packer
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "modnet"))
from pack_modnet import kmeans1d, pack_bits, unpack  # noqa: E402

BITS = 8
SCALE = 4


class _Storage:
    def __init__(self, key):
        self.key = key


class _FloatStorage:
    pass


def _rebuild(storage, offset, size, stride, *_):
    return ("tensor", storage, offset, tuple(size), tuple(stride))


class _Unpickler(pickle.Unpickler):
    def find_class(self, module, name):
        if (module, name) == ("collections", "OrderedDict"):
            return collections.OrderedDict
        if (module, name) == ("torch._utils", "_rebuild_tensor_v2"):
            return _rebuild
        if (module, name) == ("torch", "FloatStorage"):
            return _FloatStorage
        raise pickle.UnpicklingError("refused: %s.%s" % (module, name))

    def persistent_load(self, pid):
        kind, cls, key, _location, _count = pid
        if kind != "storage" or cls is not _FloatStorage:
            raise pickle.UnpicklingError("refused storage")
        return _Storage(key)


def read_weights(path):
    z = zipfile.ZipFile(path)
    pkl = [n for n in z.namelist() if n.endswith("data.pkl")][0]
    root = pkl[: -len("data.pkl")]
    obj = _Unpickler(z.open(pkl)).load()
    params = obj.get("params_ema") or obj.get("params") or obj
    out = collections.OrderedDict()
    for name, (_, st, off, size, stride) in params.items():
        raw = np.frombuffer(z.read(root + "data/" + st.key), np.float32)
        n = int(np.prod(size)) if size else 1
        expect = tuple(int(np.prod(size[i + 1 :])) for i in range(len(size)))
        assert stride == expect, (name, size, stride)
        out[name] = raw[off : off + n].reshape(size).copy()
    return out


def build_onnx(sd):
    nodes, inits = [], []
    cur = "input"
    for j in sorted({int(k.split(".")[1]) for k in sd}):
        w = sd["body.%d.weight" % j]
        if w.ndim == 4:
            inits += [numpy_helper.from_array(w, "w%d" % j), numpy_helper.from_array(sd["body.%d.bias" % j], "b%d" % j)]
            nodes.append(helper.make_node("Conv", [cur, "w%d" % j, "b%d" % j], ["c%d" % j], kernel_shape=[3, 3], pads=[1, 1, 1, 1]))
            cur = "c%d" % j
        else:
            inits.append(numpy_helper.from_array(w.reshape(-1, 1, 1).astype(np.float32), "p%d" % j))
            nodes.append(helper.make_node("PRelu", [cur, "p%d" % j], ["a%d" % j]))
            cur = "a%d" % j
    nodes.append(helper.make_node("DepthToSpace", [cur], ["shuffled"], blocksize=SCALE, mode="CRD"))
    inits.append(numpy_helper.from_array(np.array([1, 1, SCALE, SCALE], np.float32), "scales"))
    nodes.append(helper.make_node("Resize", ["input", "", "scales"], ["base"], mode="nearest"))
    nodes.append(helper.make_node("Add", ["shuffled", "base"], ["output"]))
    graph = helper.make_graph(
        nodes,
        "srvgg_compact",
        [helper.make_tensor_value_info("input", TensorProto.FLOAT, [1, 3, "h", "w"])],
        [helper.make_tensor_value_info("output", TensorProto.FLOAT, [1, 3, "H", "W"])],
        inits,
    )
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 13)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    return model.SerializeToString()


def pack(data):
    model = onnx.load_from_string(data)
    weight_names = {n.input[1] for n in model.graph.node if n.op_type == "Conv"}
    entries = []
    for init in model.graph.initializer:
        count = int(np.prod(init.dims))
        if init.name not in weight_names or count < 256:
            continue
        off = data.find(init.raw_data)
        assert off >= 0 and data.find(init.raw_data, off + 1) < 0, init.name
        a = numpy_helper.to_array(init).astype(np.float32)
        ch = a.shape[0]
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
    return bytes(out)


def main():
    src, dst = sys.argv[1], sys.argv[2]
    data = build_onnx(read_weights(src))
    packed = pack(data)
    open(dst, "wb").write(packed)
    print("packed %d -> %d bytes" % (len(data), len(packed)))
    rebuilt = unpack(packed)
    assert len(rebuilt) == len(data)
    onnx.checker.check_model(onnx.load_from_string(rebuilt))
    if len(sys.argv) > 3:
        import onnxruntime as ort
        from PIL import Image

        x = (np.asarray(Image.open(sys.argv[3]).convert("RGB"), np.float32) / 255)[:128, :128].transpose(2, 0, 1)[None].copy()
        ref = np.clip(ort.InferenceSession(data, providers=["CPUExecutionProvider"]).run(None, {"input": x})[0], 0, 1)
        got = np.clip(ort.InferenceSession(rebuilt, providers=["CPUExecutionProvider"]).run(None, {"input": x})[0], 0, 1)
        mse = float(((ref - got) ** 2).mean())
        print("difference to the float network: PSNR %.1f dB, largest %.3f" % (10 * np.log10(1 / max(mse, 1e-12)), np.abs(ref - got).max()))


if __name__ == "__main__":
    main()
