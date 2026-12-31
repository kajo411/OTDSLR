# OTDSLR Neural Model

The app looks for the optional NAFNet SIDD width-32 ONNX model at:

`<app-private-files>/models/otdslr_nafnet_sidd.onnx`

Expected model contract:
- Input: `input`, float32 NCHW `[1, 3, 768, 768]`
- Output: `output`, float32 NCHW `[1, 3, 768, 768]`
- RGB values normalized to `[0, 1]`
- Architecture: NAFNet width-32, trained on SIDD smartphone denoising data
- Model and training code license: MIT (retain upstream notices)

The ONNX binary is deliberately not checked into this repository yet. Before distributing it, pin the exact source checkpoint/export, verify its SHA-256 and include the upstream MIT notice. Until a valid model is provisioned, OTDSLR automatically uses AdaptiveDenoiseEngine. No neural inference is claimed while the model is absent.

Reference model card: darktable-org/darktable-ai, models/denoise-nafnet.
