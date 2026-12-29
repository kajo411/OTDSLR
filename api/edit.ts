import type { VercelRequest, VercelResponse } from "@vercel/node";
import sharp from "sharp";

export const config = { api: { bodyParser: { sizeLimit: "4mb" } }, maxDuration: 60 };

const MODEL = "gemini-3.1-flash-image";
const MAX_IMAGE_BASE64_LENGTH = 3_750_000;
const ALLOWED_RATIOS = new Set(["1:1","4:3","3:2","16:9","21:9","3:4","2:3","9:16","4:5","5:4"]);

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  if (req.method !== "POST") { res.setHeader("Allow", "POST"); return res.status(405).json({ error: "Method not allowed" }); }

  const apiKey = process.env.GEMINI_API_KEY;
  const appToken = process.env.OTDSLR_ACCESS_TOKEN;
  if (!apiKey || !appToken) return res.status(503).json({ error: "Cloud AI service is not configured" });

  const authorization = req.headers.authorization ?? "";
  const suppliedToken = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!constantTimeEqual(suppliedToken, appToken)) return res.status(401).json({ error: "Unauthorized cloud request" });

  const { imageBase64, mimeType, prompt, aspectRatio } = req.body ?? {};
  if (typeof imageBase64 !== "string" || imageBase64.length === 0 || imageBase64.length > MAX_IMAGE_BASE64_LENGTH ||
      typeof prompt !== "string" || prompt.length < 20 || prompt.length > 12_000 || mimeType !== "image/jpeg" ||
      !/^[A-Za-z0-9+/]+=*$/.test(imageBase64) || !ALLOWED_RATIOS.has(aspectRatio)) {
    return res.status(400).json({ error: "Invalid image edit request" });
  }

  try {
    const googleResponse = await fetch("https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent", {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      body: JSON.stringify({
        contents: [{ role: "user", parts: [{ text: prompt }, { inlineData: { mimeType, data: imageBase64 } }] }],
        generationConfig: { responseModalities: ["IMAGE"], thinkingConfig: { thinkingLevel: "MINIMAL" }, imageConfig: { aspectRatio, imageSize: "2K" } },
      }),
    });
    const payload = await googleResponse.json().catch(() => ({}));
    if (!googleResponse.ok) {
      const providerMessage = payload?.error?.message;
      return res.status(502).json({ error: typeof providerMessage === "string" ? providerMessage.slice(0, 400) : "Image model request failed" });
    }
    const parts = payload?.candidates?.[0]?.content?.parts ?? [];
    const imagePart = parts.find((part: any) => typeof part?.inlineData?.data === "string" &&
      typeof part?.inlineData?.mimeType === "string" && part.inlineData.mimeType.startsWith("image/"));
    if (!imagePart) return res.status(502).json({ error: "The image model did not return an edited image. Please try again." });
        const jpeg = await sharp(Buffer.from(imagePart.inlineData.data, "base64"))
      .rotate()
      .jpeg({ quality: 92, mozjpeg: true })
      .toBuffer();
    return res.status(200).json({ imageBase64: jpeg.toString("base64"), mimeType: "image/jpeg", model: MODEL });
  } catch {
    return res.status(502).json({ error: "Unable to reach the image model" });
  }
}

function constantTimeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let difference = 0;
  for (let i = 0; i < a.length; i++) difference |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return difference === 0;
}