"""
Comprime el modelo WD probando varios métodos y se queda con el MÁS CHICO que
responda casi igual que el original con imágenes reales de prueba:

  1. int8-dinamico : pesos y cálculos en INT8 (Conv, MatMul, Gemm). ~1/4 del tamaño.
  2. int8-pesos    : pesos guardados en INT8 por canal; cálculos en float32. ~1/4.
  3. int8-e2       : INT8 estático (calibrado con imágenes) en las convoluciones 1x1 que
                     expanden canales de todas las etapas y en las que los reducen solo en la
                     etapa 2; GELU fusionada. ~170 MB; en el CI ARM, 445 ms/imagen contra
                     1141 de fp16-pesos. Se verifica por decisiones, no por diferencia exacta.
                     Se elige y verifica en ARM: en x86 el INT8 redondea distinto.
  4. fp16-pesos    : pesos guardados en float16; cálculos en float32. ~1/2.
  5. original      : si ninguno pasa la verificación.

Uso: python quantize_model.py <model_fp32.onnx> <selected_tags.csv> <salida.onnx> <carpeta_imagenes>
                              [<carpeta_fotos_comunes>]
"""
import collections
import re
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
# int8-e2 se acepta si no cambia ninguna decisión (Miku/Teto >= HIT) y el promedio de los
# rasgos se mueve poco. Su diferencia máxima puntual (~0,47) supera MAX_TRACKED_DIFF.
HIT = 0.6
E2_MEAN_TRACKED_DIFF = 0.035
# Fotos comunes (sin Miku ni Teto) para calibrar y buscar falsos positivos.
GENERIC = ("landscape photograph", "food photograph", "street photography", "scanned document",
           "cat photograph", "family photograph", "screenshot")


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


def set_variable_dims(model):
    """Lote ("batch") y tamaño de imagen ("height", "width") variables."""
    for value in list(model.graph.input) + list(model.graph.output):
        dims = value.type.tensor_type.shape.dim
        if len(dims) > 0:
            dims[0].ClearField("dim_value")
            dims[0].dim_param = "batch"
    for value in model.graph.input:
        dims = value.type.tensor_type.shape.dim
        if len(dims) == 4:
            for k, name in ((1, "height"), (2, "width")):
                dims[k].ClearField("dim_value")
                dims[k].dim_param = name
    del model.graph.value_info[:]


def fuse_gelu(model, op_type="FastGelu"):
    """x * 0.5 * (1 + erf(x / sqrt2)) -> com.microsoft.FastGelu(x). Devuelve cuántas fusionó."""
    g = model.graph
    c = {i.name: numpy_helper.to_array(i) for i in g.initializer}
    for n in g.node:
        if n.op_type == "Constant":
            c[n.output[0]] = numpy_helper.to_array(n.attribute[0].t)
    prod = {o: n for n in g.node for o in n.output}
    cons = collections.defaultdict(list)
    for n in g.node:
        for i in n.input:
            cons[i].append(n)

    def scalar(name, val, tol=1e-3):
        return name in c and c[name].size == 1 and abs(float(c[name].reshape(-1)[0]) - val) < tol

    def other(n, name):
        return n.input[1] if n.input[0] == name else n.input[0]

    remove, add = set(), {}
    for e in [n for n in g.node if n.op_type == "Erf"]:
        pre = prod.get(e.input[0])
        if pre is None:
            continue
        if pre.op_type == "Div" and scalar(pre.input[1], 2 ** 0.5):
            x = pre.input[0]
        elif pre.op_type == "Mul" and (scalar(pre.input[1], 2 ** -0.5) or scalar(pre.input[0], 2 ** -0.5)):
            x = pre.input[0] if scalar(pre.input[1], 2 ** -0.5) else pre.input[1]
        else:
            continue
        a = cons[e.output[0]]
        if len(a) != 1 or a[0].op_type != "Add" or not scalar(other(a[0], e.output[0]), 1.0):
            continue
        a = a[0]
        m1 = cons[a.output[0]]
        if len(m1) != 1 or m1[0].op_type != "Mul":
            continue
        m1 = m1[0]
        o1 = other(m1, a.output[0])
        chain = [pre, e, a, m1]
        if o1 == x:
            m2 = cons[m1.output[0]]
            if len(m2) != 1 or m2[0].op_type != "Mul" or not scalar(other(m2[0], m1.output[0]), 0.5):
                continue
            chain.append(m2[0])
            out = m2[0].output[0]
        elif (prod.get(o1) is not None and prod[o1].op_type == "Mul" and x in prod[o1].input
              and any(scalar(i, 0.5) for i in prod[o1].input)):
            if len(cons[o1]) != 1:
                continue
            chain.append(prod[o1])
            out = m1.output[0]
        elif scalar(o1, 0.5):
            m2 = cons[m1.output[0]]
            if len(m2) != 1 or m2[0].op_type != "Mul" or other(m2[0], m1.output[0]) != x:
                continue
            chain.append(m2[0])
            out = m2[0].output[0]
        else:
            continue
        remove.update(id(n) for n in chain)
        add[id(e)] = helper.make_node(op_type, [x], [out], domain="com.microsoft", name=e.name + "_gelu")
    # Cada GELU va donde estaba su Erf (orden topológico).
    nodes = [add[id(n)] if id(n) in add else n for n in g.node if id(n) not in remove or id(n) in add]
    del g.node[:]
    g.node.extend(nodes)
    if add and not any(o.domain == "com.microsoft" for o in model.opset_import):
        model.opset_import.append(helper.make_opsetid("com.microsoft", 1))
    return len(add)


def int8_e2_model(fp32, path, calib):
    """INT8 estático QDQ: pw1 en todas las etapas + pw2 solo en la etapa 2 (ver docstring)."""
    from onnxruntime.quantization import (CalibrationDataReader, CalibrationMethod, QuantFormat,
                                          quantize_static)
    if not calib:
        raise RuntimeError("sin imágenes para calibrar")
    model = onnx.load(fp32)
    patch_reshapes(model)
    set_variable_dims(model)
    base = path + ".base.onnx"
    onnx.save(model, base)

    weights = {i.name: list(i.dims) for i in model.graph.initializer}
    convs = [n for n in model.graph.node if n.op_type == "Conv"]
    group = lambda n: next((a.i for a in n.attribute if a.name == "group"), 1)
    pointwise = [n for n in convs if group(n) == 1 and len(weights.get(n.input[1], [])) == 4
                 and weights[n.input[1]][2] == 1]
    depthwise = [n.name for n in convs if group(n) > 1]
    pw2 = [n.name for n in pointwise if weights[n.input[1]][0] < weights[n.input[1]][1]]
    stage = lambda name: int(m.group(1)) if (m := re.search(r"block(\d)_", name)) else -1
    pw2_e2 = [n for n in pw2 if stage(n) == 2]
    print(f"  Conv {len(convs)}, depthwise {len(depthwise)}, pw2 {len(pw2)} (etapa 2: {len(pw2_e2)})")
    if not pw2_e2:
        raise RuntimeError("no se reconocieron las etapas del modelo")
    exclude = [convs[0].name] + depthwise + [n for n in pw2 if n not in pw2_e2]
    del model

    in_name = ort.InferenceSession(base, providers=["CPUExecutionProvider"]).get_inputs()[0].name

    class Reader(CalibrationDataReader):
        def __init__(self):
            self.it = iter([{in_name: x} for x in calib])

        def get_next(self):
            return next(self.it, None)

    quantize_static(base, path, Reader(), quant_format=QuantFormat.QDQ, per_channel=True,
                    weight_type=QuantType.QInt8, activation_type=QuantType.QUInt8,
                    op_types_to_quantize=["Conv"], nodes_to_exclude=exclude,
                    calibrate_method=CalibrationMethod.MinMax,
                    extra_options={"CalibMaxIntermediateOutputs": 3})
    os.remove(base)
    model = onnx.load(path)
    print(f"  GELU fusionadas: {fuse_gelu(model)}")
    return model


def make_candidates(fp32, workdir, calib):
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

    def int8_e2():
        path = os.path.join(workdir, "int8_e2.onnx")
        return save(int8_e2_model(fp32, path, calib), path)

    # (nombre, constructor, verificación: "exacta" o "decisiones")
    return [("int8-dinamico", int8_dynamic, "exacta"), ("int8-pesos", int8_weights, "exacta"),
            ("int8-e2", int8_e2, "decisiones"), ("fp16-pesos", fp16_weights, "exacta")]


def main():
    fp32, tags_csv, out, images_dir = sys.argv[1:5]
    generic_dir = sys.argv[5] if len(sys.argv) > 5 else None
    workdir = os.path.join(os.path.dirname(fp32), "candidates")
    shutil.rmtree(workdir, ignore_errors=True)
    os.makedirs(workdir)
    fetch_test_images(images_dir)
    if generic_dir:
        fetch_test_images(generic_dir, per_query=6, queries=GENERIC)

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

    generic = []
    for p in sorted(glob.glob(os.path.join(generic_dir, "*"))) if generic_dir else []:
        try:
            generic.append(preprocess(p, size))
        except Exception:
            pass
    # Calibración de int8-e2: igual que en el diagnóstico (todas las de prueba + 1 de cada 3 comunes).
    calib = [x for name, x in inputs if not name.startswith("sintetica")] + generic[::3]

    t0 = time.time()
    reference = [ref.run(None, {in_name: x})[0][0] for _, x in inputs]
    ref_ms = (time.time() - t0) / len(inputs) * 1000
    reference_generic = [ref.run(None, {in_name: x})[0][0] for x in generic]
    del ref
    print(f"original: {os.path.getsize(fp32) / 1e6:.0f} MB, {ref_ms:.0f} ms/imagen; "
          f"fotos comunes: {len(generic)}, calibración: {len(calib)}")
    hit = lambda o: max(o[miku], o[teto]) >= HIT

    passed = []
    for label, build, check in make_candidates(fp32, workdir, calib):
        print(f"--- {label}")
        try:
            path = build()
            sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
            t0 = time.time()
            outs = [sess.run(None, {in_name: x})[0][0] for _, x in inputs]
            ms = (time.time() - t0) / len(inputs) * 1000
            outs_generic = [sess.run(None, {in_name: x})[0][0] for x in generic] if check == "decisiones" else []
            del sess
        except Exception as e:
            print(f"  descartado: {type(e).__name__}: {str(e)[:300]}")
            continue
        tracked = np.array([np.abs(a - b)[tracked_idx] for a, b in zip(reference, outs)])
        worst = max(range(len(outs)), key=lambda i: tracked[i].max())
        mb = os.path.getsize(path) / 1e6
        if check == "decisiones":
            positives = sum(map(hit, reference))
            lost = sum(hit(a) and not hit(b) for a, b in zip(reference, outs))
            new = sum(hit(b) and not hit(a) for a, b in zip(reference, outs))
            false_pos = sum(hit(b) and not hit(a) for a, b in zip(reference_generic, outs_generic))
            print(f"  Miku/Teto: {positives} encontradas, perdidas {lost}, nuevas {new}; "
                  f"falsos positivos en fotos comunes {false_pos}/{len(generic)}")
            for (name, _), a, b in zip(inputs, reference, outs):
                if hit(a) != hit(b):
                    print(f"    {'perdida' if hit(a) else 'nueva'} {name}: miku {a[miku]:.3f}->{b[miku]:.3f}, "
                          f"teto {a[teto]:.3f}->{b[teto]:.3f} (umbral {HIT})")
            precise = (positives > 0 and len(generic) > 0 and lost == 0 and new == 0 and false_pos == 0
                       and tracked.mean() <= E2_MEAN_TRACKED_DIFF)
        else:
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
    patched = patch_reshapes(model)  # 0 si ya venía adaptado (int8-e2)
    # Tamaño de imagen variable: los celulares lentos pueden analizar a menor resolución.
    set_variable_dims(model)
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
        # El Reshape de vuelta usa la forma real de la entrada (lote y tamaño variables).
        replacement[bn.name].insert(0, helper.make_node("Shape", [reshape.input[0]], [p + "_shape"]))
        for back in consumers.get(bn.output[0], []):
            if back.op_type == "Reshape":
                back.input[1] = p + "_shape"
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
        size = 448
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
        size = 448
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
