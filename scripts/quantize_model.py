"""
Comprime el modelo WD probando varios métodos y se queda con el MÁS CHICO que
responda casi igual que el original con imágenes reales de prueba:

  1. int8-dinamico : pesos y cálculos en INT8 (Conv, MatMul, Gemm). ~1/4 del tamaño.
  2. int8-pesos    : pesos guardados en INT8 por canal; cálculos en float32. ~1/4.
  3. fp16-pesos    : pesos guardados en float16; cálculos en float32. ~1/2.
  4. original      : si ninguno pasa la verificación.

Uso: python quantize_model.py <model_fp32.onnx> <selected_tags.csv> <salida.onnx> <carpeta_imagenes>
"""
import csv
import glob
import json
import os
import shutil
import sys
import urllib.parse
import urllib.request

import time

import numpy as np
import onnx
from onnx import helper, numpy_helper, TensorProto
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic
from PIL import Image

TRACKED = [
    "hatsune_miku", "kasane_teto", "aqua_hair", "twintails", "very_long_hair", "headset",
    "necktie", "aqua_necktie", "detached_sleeves", "aqua_eyes", "number_tattoo",
    "shoulder_tattoo", "red_hair", "twin_drills", "drill_hair", "red_eyes", "ahoge", "medium_hair",
]
# Diferencia máxima tolerada en las etiquetas que usa la app.
MAX_TRACKED_DIFF = 0.08
MEAN_TRACKED_DIFF = 0.015
# No se acepta un modelo más lento que esto respecto del original.
MAX_SLOWDOWN = 1.5


def fetch_test_images(folder, per_query=15, queries=("Hatsune Miku", "Kasane Teto", "Vocaloid illustration")):
    """Descarga imágenes libres de Wikimedia Commons (si hay red)."""
    os.makedirs(folder, exist_ok=True)
    if glob.glob(os.path.join(folder, "*")):
        return
    headers = {"User-Agent": "AnimeOrganizer-CI/1.0 (model quantization check)"}
    for query in queries:
        params = urllib.parse.urlencode({
            "action": "query", "format": "json", "generator": "search", "gsrnamespace": 6,
            "gsrsearch": f"{query} filetype:bitmap", "gsrlimit": per_query,
            "prop": "imageinfo", "iiprop": "url|mime", "iiurlwidth": 512,
        })
        try:
            req = urllib.request.Request("https://commons.wikimedia.org/w/api.php?" + params, headers=headers)
            pages = json.load(urllib.request.urlopen(req, timeout=30)).get("query", {}).get("pages", {})
        except Exception as e:
            print(f"  (sin imágenes de prueba para {query}: {e})")
            continue
        for pid, page in pages.items():
            info = (page.get("imageinfo") or [{}])[0]
            url = info.get("thumburl")
            if not url or info.get("mime") not in ("image/jpeg", "image/png"):
                continue
            try:
                req = urllib.request.Request(url, headers=headers)
                data = urllib.request.urlopen(req, timeout=30).read()
                with open(os.path.join(folder, f"{pid}.img"), "wb") as f:
                    f.write(data)
            except Exception:
                pass
    print(f"Imágenes de prueba: {len(glob.glob(os.path.join(folder, '*')))}")


def preprocess(path, size):
    """Igual que la app: centrar sobre fondo blanco, 448x448, BGR, 0-255."""
    img = Image.open(path)
    img.seek(0)
    img = img.convert("RGBA")
    canvas = Image.new("RGBA", img.size, (255, 255, 255, 255))
    canvas.alpha_composite(img)
    img = canvas.convert("RGB")
    scale = size / max(img.size)
    w, h = max(1, round(img.width * scale)), max(1, round(img.height * scale))
    img = img.resize((w, h), Image.BICUBIC)
    square = Image.new("RGB", (size, size), (255, 255, 255))
    square.paste(img, ((size - w) // 2, (size - h) // 2))
    arr = np.asarray(square, dtype=np.float32)[:, :, ::-1]  # RGB -> BGR
    return np.ascontiguousarray(arr[None, ...])


def weight_targets(model, min_size=4096):
    """Pesos (initializers) que usan Conv/MatMul/Gemm como segunda entrada, con su eje de salida."""
    inits = {i.name: i for i in model.graph.initializer}
    targets = {}
    for node in model.graph.node:
        if node.op_type not in ("Conv", "MatMul", "Gemm") or len(node.input) < 2:
            continue
        name = node.input[1]
        init = inits.get(name)
        if init is None or init.data_type != TensorProto.FLOAT or name in targets:
            continue
        dims = list(init.dims)
        if np.prod(dims) < min_size:
            continue
        if node.op_type == "Conv":
            axis = 0
        elif node.op_type == "Gemm":
            trans_b = next((a.i for a in node.attribute if a.name == "transB"), 0)
            axis = 0 if trans_b else 1
        else:
            axis = len(dims) - 1
        targets[name] = axis
    return targets


def replace_initializers(model, builder):
    """Reemplaza cada peso por una versión comprimida + un nodo que lo reconstruye."""
    g = model.graph
    targets = weight_targets(model)
    keep, new_nodes = [], []
    for init in g.initializer:
        if init.name not in targets:
            keep.append(init)
            continue
        arr = numpy_helper.to_array(init)
        inits, node = builder(init.name, arr, targets[init.name])
        keep.extend(inits)
        new_nodes.append(node)
    del g.initializer[:]
    g.initializer.extend(keep)
    # En modelos viejos los pesos también figuran como entradas del grafo.
    inputs = [i for i in g.input if i.name not in targets]
    del g.input[:]
    g.input.extend(inputs)
    nodes = list(g.node)
    del g.node[:]
    g.node.extend(new_nodes + nodes)
    return model


def int8_weights_builder(name, arr, axis):
    other = tuple(i for i in range(arr.ndim) if i != axis)
    scale = np.abs(arr).max(axis=other) / 127.0
    scale[scale == 0] = 1e-12
    shape = [1] * arr.ndim
    shape[axis] = -1
    q = np.clip(np.round(arr / scale.reshape(shape)), -127, 127).astype(np.int8)
    inits = [
        numpy_helper.from_array(q, name + "_q"),
        numpy_helper.from_array(scale.astype(np.float32), name + "_scale"),
        numpy_helper.from_array(np.zeros_like(scale, dtype=np.int8), name + "_zp"),
    ]
    node = helper.make_node("DequantizeLinear", [name + "_q", name + "_scale", name + "_zp"], [name],
                            axis=axis, name=name + "_dq")
    return inits, node


def fp16_weights_builder(name, arr, axis):
    inits = [numpy_helper.from_array(arr.astype(np.float16), name + "_fp16")]
    node = helper.make_node("Cast", [name + "_fp16"], [name], to=TensorProto.FLOAT, name=name + "_cast")
    return inits, node


def make_candidates(fp32, workdir):
    base = onnx.load(fp32)
    ir_version = base.ir_version
    opset = next(o.version for o in base.opset_import if o.domain in ("", "ai.onnx"))
    print(f"Modelo: IR {ir_version}, opset {opset}, {len(base.graph.node)} nodos")
    del base

    def save(model, path):
        model.ir_version = min(model.ir_version, ir_version)  # Compatible con ONNX Runtime 1.20
        onnx.save(model, path)
        return path

    def int8_dynamic():
        path = os.path.join(workdir, "int8_dynamic.onnx")
        quantize_dynamic(fp32, path, op_types_to_quantize=["Conv", "MatMul", "Gemm"],
                         weight_type=QuantType.QUInt8)
        return save(onnx.load(path), path)

    def int8_weights():
        if opset < 13:
            raise RuntimeError("requiere opset 13 o más")
        return save(replace_initializers(onnx.load(fp32), int8_weights_builder),
                    os.path.join(workdir, "int8_weights.onnx"))

    def fp16_weights():
        return save(replace_initializers(onnx.load(fp32), fp16_weights_builder),
                    os.path.join(workdir, "fp16_weights.onnx"))

    return [("int8-dinamico", int8_dynamic), ("int8-pesos", int8_weights), ("fp16-pesos", fp16_weights)]


def main():
    fp32, tags_csv, out, images_dir = sys.argv[1:5]
    workdir = os.path.join(os.path.dirname(fp32), "candidates")
    shutil.rmtree(workdir, ignore_errors=True)
    os.makedirs(workdir)
    fetch_test_images(images_dir)

    with open(tags_csv, newline="", encoding="utf-8") as f:
        names = [row["name"] for row in csv.DictReader(f)]
    tracked_idx = [names.index(t) for t in TRACKED if t in names]
    miku, teto = names.index("hatsune_miku"), names.index("kasane_teto")

    ref = ort.InferenceSession(fp32, providers=["CPUExecutionProvider"])
    in_name = ref.get_inputs()[0].name
    size = ref.get_inputs()[0].shape[1]
    if not isinstance(size, int):
        size = 448

    inputs = []
    for p in sorted(glob.glob(os.path.join(images_dir, "*"))):
        try:
            inputs.append((os.path.basename(p), preprocess(p, size)))
        except Exception as e:  # imagen dañada: se ignora
            print(f"  (se ignora {p}: {e})")
    if len(inputs) < 5:
        print("Pocas imágenes de prueba: se agregan imágenes sintéticas.")
        rng = np.random.default_rng(0)
        for i in range(8):
            base = rng.uniform(0, 255, (1, 8, 8, 3)).astype(np.float32)
            inputs.append((f"sintetica{i}", np.kron(base, np.ones((1, size // 8, size // 8, 1), np.float32))))

    t0 = time.time()
    reference = [ref.run(None, {in_name: x})[0][0] for _, x in inputs]
    ref_ms = (time.time() - t0) / len(inputs) * 1000
    del ref
    print(f"original: {os.path.getsize(fp32) / 1e6:.0f} MB, {ref_ms:.0f} ms/imagen")

    passed = []
    for label, build in make_candidates(fp32, workdir):
        print(f"--- {label}")
        try:
            path = build()
            sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
            t0 = time.time()
            outs = [sess.run(None, {in_name: x})[0][0] for _, x in inputs]
            ms = (time.time() - t0) / len(inputs) * 1000
            del sess
        except Exception as e:
            print(f"  descartado: {type(e).__name__}: {str(e)[:300]}")
            continue
        tracked = np.array([np.abs(a - b)[tracked_idx] for a, b in zip(reference, outs)])
        worst = max(range(len(outs)), key=lambda i: tracked[i].max())
        mb = os.path.getsize(path) / 1e6
        precise = tracked.max() <= MAX_TRACKED_DIFF and tracked.mean() <= MEAN_TRACKED_DIFF
        fast = ms <= ref_ms * MAX_SLOWDOWN
        ok = precise and fast
        verdict = "PASA" if ok else ("NO PASA (precisión)" if not precise else "NO PASA (lento)")
        print(f"  {mb:.0f} MB, {ms:.0f} ms/imagen, dif. máxima {tracked.max():.4f}, media {tracked.mean():.4f} "
              f"-> {verdict}")
        print(f"  peor imagen {inputs[worst][0]}: miku {reference[worst][miku]:.3f}->{outs[worst][miku]:.3f}, "
              f"teto {reference[worst][teto]:.3f}->{outs[worst][teto]:.3f}")
        if ok:
            passed.append((mb, label, path))

    if passed:
        mb, label, path = min(passed)
        print(f"ELEGIDO: {label} ({mb:.0f} MB)")
    else:
        path = fp32
        print("AVISO: ningún método mantuvo la precisión; se usa el modelo original.")
    fix_batch_size(path, out)
    shutil.rmtree(workdir, ignore_errors=True)


def fix_batch_size(src, dst):
    """
    Intenta dejar el tamaño de lote variable ("batch") para que la app analice varias
    imágenes por pasada. El modelo convertido trae el lote 1 escrito dentro de sus
    Reshape; se cambia ese 1 por 0 ("copiar la dimensión de la entrada") y se verifica
    que 5 imágenes juntas den lo mismo que de a una. Si no, se deja el lote fijo en 1
    (la app lo detecta y analiza de a una).
    """
    model = onnx.load(src)
    patched = patch_reshapes(model)
    for value in list(model.graph.input) + list(model.graph.output):
        dims = value.type.tensor_type.shape.dim
        if len(dims) > 0:
            dims[0].ClearField("dim_value")
            dims[0].dim_param = "batch"
    del model.graph.value_info[:]
    onnx.save(model, dst)
    print(f"Reshape adaptados al lote variable: {patched}")
    if batch_consistent(dst):
        print("Original, de a una:")
        report_batch_speed(src, sizes=(1,))
        print("Adaptado para lotes:")
        report_batch_speed(dst)
    else:
        print("El lote variable no da los mismos resultados: se deja fijo en 1.")
        model = onnx.load(src)
        for value in list(model.graph.input) + list(model.graph.output):
            dims = value.type.tensor_type.shape.dim
            if len(dims) > 0 and not dims[0].HasField("dim_value"):
                dims[0].ClearField("dim_param")
                dims[0].dim_value = 1
        onnx.save(model, dst)
    sess = ort.InferenceSession(dst, providers=["CPUExecutionProvider"])
    print(f"Entrada final: {sess.get_inputs()[0].shape}, salida: {sess.get_outputs()[0].shape}")


def patch_reshapes(model):
    """
    El modelo convertido de TensorFlow normaliza cada capa (LayerNorm) con un truco:
    Reshape a [1, posiciones, canales, 1] y BatchNormalization, promediando sobre el
    eje 0. Con varias imágenes ese eje mezclaría las imágenes entre sí. Se reescribe:
    las posiciones de todas las imágenes van juntas en el eje 1 ([1, lote×posiciones,
    canales, 1]) y la normalización se calcula a mano por posición, sin mezclar.
    Devuelve cuántas normalizaciones se reescribieron.
    """
    from onnx import helper, numpy_helper
    g = model.graph
    opset = next((o.version for o in model.opset_import if o.domain in ("", "ai.onnx")), 13)
    inits = {i.name: i for i in g.initializer}
    const_nodes = {n.output[0]: n for n in g.node if n.op_type == "Constant"}

    def get_const(name):
        if name in inits:
            return numpy_helper.to_array(inits[name])
        n = const_nodes.get(name)
        if n is not None:
            for a in n.attribute:
                if a.name == "value":
                    return numpy_helper.to_array(a.t)
        return None

    def set_const(name, value):
        arr = np.asarray(value, dtype=np.int64)
        if name in inits:
            inits[name].CopyFrom(numpy_helper.from_array(arr, name))
        else:
            for a in const_nodes[name].attribute:
                if a.name == "value":
                    a.t.CopyFrom(numpy_helper.from_array(arr))

    producer = {o: n for n in g.node for o in n.output}
    consumers = {}
    for n in g.node:
        for i in n.input:
            consumers.setdefault(i, []).append(n)

    count = 0
    replacement = {}  # nombre del BatchNormalization -> nodos nuevos
    for bn in [n for n in g.node if n.op_type == "BatchNormalization"]:
        reshape = producer.get(bn.input[0])
        if reshape is None or reshape.op_type != "Reshape":
            continue
        shape = get_const(reshape.input[1])
        if shape is None or len(shape) != 4 or shape[0] != 1 or shape[3] != 1:
            continue
        x = reshape.output[0]
        # Copia propia de la forma (puede estar compartida) con las posiciones de todo el lote.
        shape_name = reshape.input[1] + "__lote"
        if shape_name not in inits:
            g.initializer.append(numpy_helper.from_array(np.array([1, -1, shape[2], 1], dtype=np.int64), shape_name))
            inits[shape_name] = g.initializer[-1]
        reshape.input[1] = shape_name
        eps = next((a.f for a in bn.attribute if a.name == "epsilon"), 1e-5)
        p = bn.name + "__ln"
        g.initializer.append(numpy_helper.from_array(np.array(eps, dtype=np.float32), p + "_eps"))
        if opset >= 18:
            g.initializer.append(numpy_helper.from_array(np.array([0, 2, 3], dtype=np.int64), p + "_axes"))
            mean = helper.make_node("ReduceMean", [x, p + "_axes"], [p + "_mean"], keepdims=1)
            var = helper.make_node("ReduceMean", [p + "_sq", p + "_axes"], [p + "_var"], keepdims=1)
        else:
            mean = helper.make_node("ReduceMean", [x], [p + "_mean"], axes=[0, 2, 3], keepdims=1)
            var = helper.make_node("ReduceMean", [p + "_sq"], [p + "_var"], axes=[0, 2, 3], keepdims=1)
        replacement[bn.name] = [
            mean,
            helper.make_node("Sub", [x, p + "_mean"], [p + "_d"]),
            helper.make_node("Mul", [p + "_d", p + "_d"], [p + "_sq"]),
            var,
            helper.make_node("Add", [p + "_var", p + "_eps"], [p + "_ve"]),
            helper.make_node("Sqrt", [p + "_ve"], [p + "_s"]),
            helper.make_node("Div", [p + "_d", p + "_s"], [bn.output[0]]),
        ]
        # El Reshape de vuelta toma el lote de la entrada.
        for back in consumers.get(bn.output[0], []):
            if back.op_type == "Reshape":
                bs = get_const(back.input[1])
                if bs is not None and bs[0] == 1:
                    name = back.input[1] + "__lote"
                    if name not in inits:
                        arr = bs.copy()
                        arr[0] = -1
                        g.initializer.append(numpy_helper.from_array(arr.astype(np.int64), name))
                        inits[name] = g.initializer[-1]
                    back.input[1] = name
        count += 1

    # Reemplazar cada BatchNormalization por su cálculo explícito, en el mismo lugar.
    # (Los objetos de protobuf no conservan identidad: se trabaja con copias.)
    nodes = []
    for n in g.node:
        if n.op_type == "BatchNormalization" and n.name in replacement:
            nodes.extend(replacement[n.name])
        else:
            copy = onnx.NodeProto()
            copy.CopyFrom(n)
            nodes.append(copy)
    del g.node[:]
    g.node.extend(nodes)

    # Quitar los nodos que quedaron sin uso (el cálculo viejo de media y varianza).
    while True:
        used = {i for n in g.node for i in n.input} | {o.name for o in g.output}
        keep = []
        for n in g.node:
            if any(o in used for o in n.output):
                copy = onnx.NodeProto()
                copy.CopyFrom(n)
                keep.append(copy)
        if len(keep) == len(g.node):
            break
        del g.node[:]
        g.node.extend(keep)
    return count


def batch_consistent(path):
    try:
        sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
        inp = sess.get_inputs()[0]
        size = inp.shape[1] if isinstance(inp.shape[1], int) else 448
        x = np.random.default_rng(1).uniform(0, 255, (5, size, size, 3)).astype(np.float32)
        together = sess.run(None, {inp.name: x})[0]
        alone = np.concatenate([sess.run(None, {inp.name: x[i:i + 1]})[0] for i in range(5)])
        diff = float(np.abs(together - alone).max())
        print(f"Lote de 5 vs de a una: diferencia máxima {diff:.6f}")
        return together.shape[0] == 5 and diff < 2e-3
    except Exception as e:
        print(f"El lote variable falló: {e}")
        return False


def report_batch_speed(path, sizes=(1, 3, 5, 10)):
    """Informe (no bloquea): tiempo por imagen según cuántas se analizan juntas."""
    import time
    try:
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 4
        sess = ort.InferenceSession(path, opts, providers=["CPUExecutionProvider"])
        inp = sess.get_inputs()[0]
        size = inp.shape[1] if isinstance(inp.shape[1], int) else 448
        for n in sizes:
            x = np.random.default_rng(0).uniform(0, 255, (n, size, size, 3)).astype(np.float32)
            sess.run(None, {inp.name: x})
            t = time.perf_counter()
            sess.run(None, {inp.name: x})
            print(f"Lote de {n}: {(time.perf_counter() - t) * 1000 / n:.0f} ms por imagen")
    except Exception as e:
        print(f"No se pudo medir la velocidad por lote: {e}")


if __name__ == "__main__":
    main()
