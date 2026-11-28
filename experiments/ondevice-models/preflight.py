"""Check publisher-provided ONNX weights against the on-device size limit."""

import json
from urllib.request import urlopen

SIZE_LIMIT = 300_000_000
EMBEDDING = (
    "intfloat/multilingual-e5-small",
    "614241f622f53c4eeff9890bdc4f31cfecc418b3",
    "onnx/model_qint8_avx512_vnni.onnx",
)
VERIFIERS = (
    (
        "MoritzLaurer/mDeBERTa-v3-base-mnli-xnli",
        "8adb042d524ecd5c26d3e3ba0e3fbcf7e2d0864c",
        "onnx/model_quantized.onnx",
    ),
    (
        "MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli",
        "0a71e92a985b6e1ad1828cf67ce9c459639c1dca",
        "onnx/model.onnx",
    ),
)


def probe(candidate):
    repo, revision, model_file = candidate
    url = f"https://huggingface.co/api/models/{repo}/revision/{revision}?blobs=true"
    with urlopen(url, timeout=30) as response:
        model = json.load(response)
    if model["sha"] != revision:
        raise RuntimeError(f"Unexpected revision for {repo}")
    license_name = model["cardData"]["license"]
    if license_name != "mit":
        raise RuntimeError(f"Review the changed model license for {repo}")
    files = {f["rfilename"]: f["size"] for f in model["siblings"] if "size" in f}
    model_bytes = files[model_file]
    return {
        "repository": repo,
        "revision": revision,
        "license": license_name,
        "file": model_file,
        "modelBytes": model_bytes,
    }


def main():
    embedding = probe(EMBEDDING)
    for candidate in VERIFIERS:
        verifier = probe(candidate)
        minimum_bytes = embedding["modelBytes"] + verifier["modelBytes"]
        print(json.dumps({
            "verifier": verifier,
            "embedding": embedding,
            "weightsOnlyBytes": minimum_bytes,
            "limitBytes": SIZE_LIMIT,
            "withinLimit": minimum_bytes <= SIZE_LIMIT,
        }))


if __name__ == "__main__":
    main()
