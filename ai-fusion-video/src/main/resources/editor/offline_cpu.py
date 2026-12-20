"""Fusion CPU adapter. Input layouts and image geometry follow Toonflow 2112d7c.
See Toonflow.LICENSE and demucs-web.LICENSE for the reference processors.
Only the server creates the descriptor, file names and weight list.
"""
import hashlib
import json
from pathlib import Path
import sys

import numpy as np
import onnxruntime as ort
import PIL
from PIL import Image, ImageDraw


def session(asset):
    weight = asset["weight"]
    root = Path(sys.argv[1])
    model = root / weight["file"]
    notice = root / (weight["file"] + ".license")
    if model.is_symlink() or notice.is_symlink() or model.stat().st_size != weight["size"]:
        raise ValueError("invalid weight")
    if not 0 < notice.stat().st_size <= 1048576:
        raise ValueError("invalid notice")
    payload = model.read_bytes()
    if (hashlib.sha256(payload).hexdigest() != weight["sha256"] or
            hashlib.sha256(notice.read_bytes()).hexdigest() != asset["licenseSha256"]):
        raise ValueError("model approval changed")
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    result = ort.InferenceSession(payload, options, providers=["CPUExecutionProvider"])
    result.disable_fallback()
    if result.get_providers() != ["CPUExecutionProvider"]:
        raise ValueError("CPU only")
    return result


def run(model, inputs, outputs):
    result = model.run(outputs, inputs)
    for tensor in result:
        if tensor.dtype != np.float32 or not np.isfinite(tensor).all():
            raise ValueError("invalid output values")
    return result


def parts(model, image, tool, option):
    width, height = image.size
    scale = min(512 / min(image.size), 1024 / max(image.size))
    sw, sh = (max(1, int(d * scale + .5)) for d in image.size)
    w, h = ((d + 63) // 64 * 64 for d in (sw, sh))
    pixels = np.asarray(image.resize((sw, sh), Image.Resampling.NEAREST), np.float32)
    rgb = 255 + (pixels[:, :, :3] - 255) * (pixels[:, :, 3:] / 255)
    line = tool == "LINE"
    padded = np.pad(rgb if line else rgb / 255, ((0, h - sh), (0, w - sw), (0, 0)), mode="edge")
    data, = run(model, {"rgb": padded.transpose(2, 0, 1)[None]}, ["edge_fused" if line else "parts"])
    if data.shape != (1, 1 if line else 7, h, w):
        raise ValueError("invalid feature map")
    scores = data[0, :, :sh, :sw]
    if line:
        alpha = np.rint(255 / (1 + np.exp(-scores[0].clip(-80, 80))))
        mask = 255 - alpha if option == "BLACK" else alpha
    else:
        mask = (scores.argmax(axis=0) == int(option[-1])) * 255
        if not mask.any():
            sys.exit(42)
    result = Image.fromarray(mask.astype("uint8")).resize((width, height), Image.Resampling.BILINEAR)
    if line:
        result.putalpha(image.getchannel("A"))
    elif option.startswith("CUTOUT"):
        layer = image.copy()
        alpha = np.asarray(image.getchannel("A"), np.uint16)
        opacity = (alpha * np.asarray(result, np.uint16) + 127) // 255
        if not opacity.any():
            sys.exit(42)
        layer.putalpha(Image.fromarray(opacity.astype(np.uint8)))
        return layer
    return result


def crop(image, origin, axes, side):
    transform = np.column_stack((axes, origin))
    patch = image.transform((side, side), Image.Transform.AFFINE, tuple(transform.flat), Image.Resampling.BILINEAR)
    rgba = np.asarray(patch, np.float32)
    return (rgba[:, :, :3] * (rgba[:, :, 3:] / 65025))[None]


def palms(image, detector):
    length = max(image.size)
    offset = (np.array(image.size) - length) / 2
    scale = length / 192
    data = crop(image, offset, np.eye(2) * scale, 192)
    boxes, logits = run(detector, {"input_1": data}, ["Identity", "Identity_1"])
    boxes = boxes.reshape(2016, 18) * scale
    logits = logits.reshape(2016)
    anchors = np.concatenate([
        np.repeat((np.indices((n, n))[::-1].reshape(2, -1).T + .5) * (length / n), copies, axis=0)
        for n, copies in ((24, 2), (12, 6))
    ]) + offset
    accepted = []
    for i in np.argsort(-logits):
        if logits[i] < 0 or len(accepted) == 8:
            break
        wh = boxes[i, 2:4]
        if min(wh) <= 0:
            continue
        start = anchors[i] + boxes[i, :2] - wh / 2
        end = start + wh
        area = wh.prod()
        for low, high, size in accepted:
            overlap = np.maximum(0, np.minimum(high, end) - np.maximum(low, start)).prod()
            if overlap > .3 * (size + area - overlap):
                break
        else:
            accepted.append((start, end, area))
            yield anchors[i] + boxes[i, 4:].reshape(7, 2)


def skeleton(image, detector, pose):
    result = Image.new("RGBA", image.size)
    draw = ImageDraw.Draw(result)
    fingers = [(0, 1, 2, 3, 4), (0, 5, 6, 7, 8), (5, 9, 10, 11, 12),
               (9, 13, 14, 15, 16), (13, 17, 18, 19, 20), (17, 0)]
    colors = ["#ff5750", "#f7b33d", "#4dcb76", "#2faef1", "#b771f3", "#b771f3"]
    for palm in palms(image, detector):
        x, y = palm[2] - palm[0]
        distance = np.hypot(x, y)
        if distance < 1:
            continue
        rotation = np.array([[-y, -x], [x, -y]]) / distance
        local = palm @ rotation
        size = np.ptp(local, axis=0)
        span = 3 * max(size)
        origin = rotation @ (local.min(axis=0) + (size - span) / 2 - [0, .4 * size[1]])
        axes = rotation * (span / 224)
        joints, confidence = run(pose, {"input_1": crop(image, origin, axes, 224)}, ["Identity", "Identity_1"])
        if confidence.item() < .8:
            continue
        points = joints.reshape(21, 3)[:, :2] @ axes.T + origin
        radius = max(1, round(np.linalg.norm(points - points[0], axis=1).max() / 75))
        for ids, color in zip(fingers, colors):
            draw.line([tuple(points[i]) for i in ids], fill=color, width=2 * radius)
        for px, py in points:
            draw.ellipse((px - radius, py - radius, px + radius, py + radius), fill="white")
    if not result.getbbox():
        sys.exit(42)
    return result


# HTDemucs consumes 7.8 s of 44.1 kHz stereo and a centered, normalized STFT.
WINDOW, STRIDE, FFT, HOP, BINS, FRAMES = 343980, 257985, 4096, 1024, 2048, 336
HANN = np.hanning(FFT + 1)[:-1].astype(np.float32)


def spectrum(wave):
    pad = 3 * HOP // 2
    extended = np.pad(wave, ((0, 0), (pad, pad + FRAMES * HOP - WINDOW)), mode="reflect")
    centered = np.pad(extended, ((0, 0), (BINS, BINS)), mode="reflect")
    blocks = np.lib.stride_tricks.sliding_window_view(centered, FFT, axis=1)[:, 2 * HOP::HOP][:, :FRAMES]
    freq = np.fft.rfft(blocks * HANN, norm="ortho")[:, :, :BINS].transpose(0, 2, 1)
    return np.stack([freq.real, freq.imag], axis=1).reshape(1, 4, BINS, FRAMES).astype(np.float32)


def reconstruct(planes):
    freq = (planes[::2] + 1j * planes[1::2]).transpose(0, 2, 1)
    padded = np.pad(freq, ((0, 0), (2, 2), (0, 1)))
    blocks = np.fft.irfft(padded, norm="ortho") * HANN
    length = (FRAMES + 3) * HOP + FFT
    result = np.zeros((2, length), np.float32)
    amplitude = np.zeros(length, np.float32)
    for i, block in enumerate(blocks.transpose(1, 0, 2)):
        region = slice(i * HOP, i * HOP + FFT)
        result[:, region] += block
        amplitude[region] += HANN ** 2
    start = BINS + 3 * HOP // 2
    content = slice(start, start + WINDOW)
    return result[:, content] / amplitude[content]


def separate(model, pcm, stem):
    if not 0 < len(pcm) <= 44100 * 180 or not np.isfinite(pcm).all():
        raise ValueError("invalid audio")
    voice = np.empty_like(pcm)
    overlap = WINDOW - STRIDE
    for start in range(0, len(pcm), STRIDE):
        segment = pcm[start:start + WINDOW]
        wave = np.zeros((2, WINDOW), np.float32)
        wave[:, :len(segment)] = segment.T
        outputs = run(model, {"input": wave[None], "x": spectrum(wave)}, None)
        time, freq = sorted(outputs, key=lambda output: output.ndim)
        if time.shape != (1, 4, 2, WINDOW) or freq.shape != (1, 4, 4, BINS, FRAMES):
            raise ValueError("invalid demucs outputs")
        predicted = (time[0, 3] + reconstruct(freq[0, 3])).T[:len(segment)]
        if start:
            ramp = np.arange(1, overlap + 1, dtype=np.float32)[:, None] / (overlap + 1)
            predicted[:overlap] = voice[start:start + overlap] * (1 - ramp) + predicted[:overlap] * ramp
        voice[start:start + len(segment)] = predicted
        if start + WINDOW >= len(pcm):
            break
    result = voice if stem == "VOICE" else pcm - voice
    if not np.isfinite(result).all():
        raise ValueError("invalid audio result")
    return result


def inpaint(model, image, mask):
    # One native-size crop with context on all sides. Only pad beyond the original image.
    bounds = mask.getbbox()
    if not bounds or max(bounds[2] - bounds[0], bounds[3] - bounds[1]) > 480:
        raise ValueError("invalid inpaint bounds")
    x, y = ((bounds[i] + bounds[i + 2]) // 2 - 256 for i in (0, 1))
    left, top = max(x, 0), max(y, 0)
    right, bottom = min(x + 512, image.width), min(y + 512, image.height)
    if image.getchannel("A").getextrema() != (255, 255):
        raise ValueError("opaque source required")
    source = np.asarray(image.crop((left, top, right, bottom)), np.float32)[:, :, :3]
    edge = ((top - y, y + 512 - bottom), (left - x, x + 512 - right), (0, 0))
    rgb = np.pad(source, edge, mode="edge") / 255
    region = np.asarray(mask.crop((x, y, x + 512, y + 512))) > 0
    prediction, = run(model, {"image": rgb.transpose(2, 0, 1)[None],
                               "mask": region.astype(np.float32)[None, None]}, ["output"])
    if prediction.shape != (1, 3, 512, 512) or prediction.min() < 0 or prediction.max() > 1:
        raise ValueError("expected normalized RGB output")
    result = image.copy()
    patch = Image.fromarray(np.rint(prediction[0].transpose(1, 2, 0) * 255).astype(np.uint8))
    # Keep outside-mask changes for the operator to inspect. Java applies the original antialiased mask.
    result.paste(patch, (x, y))
    return result


def main():
    ort.disable_telemetry_events()
    request = json.loads(Path("task.json").read_text("utf-8"))
    models = [session(asset) for asset in request["assets"]]
    runtime = "/".join((sys.version.split()[0], ort.__version__, np.__version__, PIL.__version__))
    if request["probe"]:
        for asset, model in zip(request["assets"], models):
            name = asset["weight"]["id"]
            inputs, outputs = {
                "palmDetection": ({"input_1"}, {"Identity", "Identity_1"}),
                "handPose": ({"input_1"}, {"Identity", "Identity_1"}),
                "teed": ({"rgb"}, {"edge_fused"}),
                "animeFace": ({"rgb"}, {"parts"}),
                "demucs": ({"input", "x"}, set()),
                "inpaint": ({"image", "mask"}, {"output"}),
            }[name]
            if {node.name for node in model.get_inputs()} != inputs:
                raise ValueError("unexpected input names")
            if not outputs.issubset({node.name for node in model.get_outputs()}):
                raise ValueError("unexpected output names")
            if name == "demucs" and len(model.get_outputs()) != 2:
                raise ValueError("expected time and frequency outputs")
        if request["assets"][0]["weight"]["id"] == "inpaint":
            sample = Image.new("RGBA", (512, 512), "#808080")
            mask = Image.new("L", sample.size)
            ImageDraw.Draw(mask).rectangle((200, 200, 224, 224), fill=255)
            inpaint(models[0], sample, mask)
        Path("runtime").write_text(runtime, "ascii")
        return
    if request["runtime"] != runtime:
        raise ValueError("runtime changed")
    tool, option = request["tool"], request["option"]
    if tool == "STEM":
        audio = np.fromfile("input.f32", dtype="<f4").reshape(-1, 2)
        separate(models[0], audio, option).astype("<f4").tofile("output.f32")
        return
    with Image.open("source", formats=("PNG", "JPEG")) as source:
        if (source.width > 4096 or source.height > 4096 or (source.format == "PNG" and source.is_animated) or
                source.getexif().get(274, 1) != 1 or source.size != (request["width"], request["height"])):
            raise ValueError("invalid picture")
        image = source.convert("RGBA")
    if tool == "INPAINT":
        with Image.open("mask.png", formats=("PNG",)) as mask:
            result = inpaint(models[0], image, mask.convert("L"))
    elif tool == "HAND":
        result = skeleton(image, *models)
    else:
        result = parts(models[0], image, tool, option)
    result.save("output.png")


if __name__ == "__main__":
    main()
