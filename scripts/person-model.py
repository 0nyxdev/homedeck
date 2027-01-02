"""Makes app/src/main/assets/person.bin from Google's person_detect.tflite (Apache 2.0, TensorFlow Lite Micro).

  uv run --python 3.12 --with numpy --with tflite --with ai-edge-litert scripts/person-model.py person_detect.tflite

Source: https://github.com/tensorflow/tflite-micro/blob/main/tensorflow/lite/micro/models/person_detect.tflite
SHA-256: 808cfdfc0cf3a6fa6f6fa26bfa379ea97c16d5db7334637766e39c3408502e9d
It only unpacks the layers, in the order PersonModel.kt reads them, and prints the scores its test expects.
"""
import struct, sys
import numpy as np, tflite
from ai_edge_litert.interpreter import Interpreter

data = bytearray(open(sys.argv[1], "rb").read())
g = tflite.Model.GetRootAs(data, 0).Subgraphs(0)
# The file says axis 3 even for one-dimensional biases and single scales, which newer runtimes refuse.
for i in range(g.TensorsLength()):
    q = g.Tensors(i).Quantization()
    if q and (q.ScaleLength() == 1 or g.Tensors(i).ShapeLength() == 1) and (o := q._tab.Offset(16)):
        struct.pack_into("<i", data, q._tab.Pos + o, 0)
m = tflite.Model.GetRootAs(data, 0); g = m.Subgraphs(0)
B = tflite.BuiltinOperator
out = bytearray()
for i in range(g.OperatorsLength()):
    op = g.Operators(i); c = m.OperatorCodes(op.OpcodeIndex()); code = max(c.BuiltinCode(), c.DeprecatedBuiltinCode())
    if code not in (B.CONV_2D, B.DEPTHWISE_CONV_2D): continue
    depthwise = code == B.DEPTHWISE_CONV_2D
    x, w, b = (g.Tensors(t) for t in op.InputsAsNumpy()); y = g.Tensors(op.OutputsAsNumpy()[0])
    opt = (tflite.DepthwiseConv2DOptions if depthwise else tflite.Conv2DOptions)()
    opt.Init(op.BuiltinOptions().Bytes, op.BuiltinOptions().Pos)
    scale = lambda t: t.Quantization().ScaleAsNumpy().astype(np.float64)
    n = y.Shape(3)
    assert not np.any(w.Quantization().ZeroPointAsNumpy())
    weights = m.Buffers(w.Buffer()).DataAsNumpy().tobytes(); bias = m.Buffers(b.Buffer()).DataAsNumpy().tobytes()
    mult = np.broadcast_to(scale(x) * scale(w) / scale(y), (n,)).astype(">f4")
    out += struct.pack(">BBHH", depthwise, opt.StrideH(), x.Shape(3), n) + weights + np.frombuffer(bias, "<i4").astype(">i4").tobytes() + mult.tobytes()
open("app/src/main/assets/person.bin", "wb").write(out)
print("person.bin", len(out), "bytes")

it = Interpreter(model_content=bytes(data)); it.allocate_tensors()
def score(px):
    it.set_tensor(it.get_input_details()[0]["index"], (px.astype(int) - 128).astype(np.int8).reshape(1, 96, 96, 1)); it.invoke()
    return (int(it.get_tensor(it.get_output_details()[0]["index"])[0, 1]) + 128) / 256
v, u = np.mgrid[0:96, 0:96]
print("flat", score(np.full((96, 96), 90)), "pattern", score((u * 7 + v * 13) % 256), "blob", score(np.where((u - 48) ** 2 + (v - 40) ** 2 < 500, 200, 60)))
for f in sys.argv[2:]:
    raw = np.fromfile(f, np.uint8); print(f, score(raw[:9216]))
