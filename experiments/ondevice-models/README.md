# Stage B2 on-device model preflight

The two roles are a three-way Natural Language Inference verifier alongside the existing quote checker, and a multilingual embedding ranker alongside the existing RRF rankers. The official publication of each candidate is pinned in `preflight.py`. The experiment branch contains the size check and its report.

Run `python3 experiments/ondevice-models/preflight.py` to fetch public metadata and reproduce the measured artifact sizes. The check reads metadata only and transfers no EAGLE inputs or user data.

| Component | Published ONNX weights | License |
| --- | ---: | --- |
| mDeBERTa v3 base, MNLI/XNLI, INT8 | 338,679,133 bytes | MIT |
| multilingual E5 small, INT8 | 118,346,824 bytes | MIT |
| MiniLMv2 L6, MNLI/XNLI, alternate publisher release | 428,127,016 bytes | MIT |

The first pair requires **457,025,957 bytes** and the alternate pair **546,473,840 bytes** in model weights before tokenizers or the official ONNX Runtime Android artifact. Both exceed the 300,000,000-byte gate. The publisher's MiniLM repository has no smaller ONNX artifact at the pinned revision. [mDeBERTa model files](https://huggingface.co/MoritzLaurer/mDeBERTa-v3-base-mnli-xnli/tree/8adb042d524ecd5c26d3e3ba0e3fbcf7e2d0864c/onnx) · [E5 model files](https://huggingface.co/intfloat/multilingual-e5-small/tree/614241f622f53c4eeff9890bdc4f31cfecc418b3/onnx) · [MiniLM model files](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli/tree/0a71e92a985b6e1ad1828cf67ce9c459639c1dca/onnx)

Reject these published pairs at the size gate. APK delta, inference and cold-start latency, load and inference RAM, three-way claim accuracy, and retrieval hit@1/hit@3 are unmeasured. The APK packaging cost and portability of the published E5 INT8 file need direct Android verification. No model inference or physical Realme C67 measurement was made. A future locally compressed derivative is a separate candidate with its own measured accuracy and size, and this experiment makes no claim about it.
