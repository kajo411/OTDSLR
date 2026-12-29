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

  // Enforce a shared 20-generation daily cap atomically across all Vercel instances.
  // Redis stores the counter; Lua prevents concurrent requests from exceeding the cap.
  const redisUrl = process.env.UPSTASH_REDIS_REST_URL;
  const redisToken = process.env.UPSTASH_REDIS_REST_TOKEN;
  if (!redisUrl || !redisToken) {
    return res.status(503).json({ error: "Daily usage protection is not configured" });
  }

  const dayKey = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Jakarta", year: "numeric", month: "2-digit", day: "2-digit",
  }).format(new Date());
  const counterKey = "otdslr:daily-generations:" + dayKey;
  try {
    const redisBaseUrl = redisUrl.endsWith("/") ? redisUrl.slice(0, -1) : redisUrl;
    const script = "local current=tonumber(redis.call('GET',KEYS[1]) or '0'); " +
      "if current >= tonumber(ARGV[1]) then return -1 end; " +
      "local next=redis.call('INCR',KEYS[1]); " +
      "if next == 1 then redis.call('EXPIRE',KEYS[1],ARGV[2]) end; " +
      "return next";
    const quotaResponse = await fetch(redisBaseUrl, {
      method: "POST",
      headers: {
        Authorization: "Bearer " + redisToken,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(["EVAL", script, "1", counterKey, "20", "172800"]),
    });
    if (!quotaResponse.ok) throw new Error("Daily quota store unavailable");
    const quotaPayload = await quotaResponse.json();
    const used = Number(quotaPayload?.result);
    if (used === -1) {
      const parts = new Intl.DateTimeFormat("en-US", {
        timeZone: "Asia/Jakarta", year: "numeric", month: "2-digit", day: "2-digit",
      }).formatToParts(new Date());
      const part = (type: string) => parts.find((item) => item.type === type)?.value ?? "0";
      const nextMidnightUtc = Date.UTC(Number(part("year")), Number(part("month")) - 1, Number(part("day")) + 1) - 7 * 60 * 60 * 1000;
      return res.status(429).json({
        error: "Daily photo limit reached (20/20). Try again after midnight Jakarta time.",
        code: "DAILY_LIMIT_REACHED",
        limit: 20,
        remaining: 0,
        resetAt: new Date(nextMidnightUtc).toISOString(),
      });
    }
    if (!Number.isSafeInteger(used) || used < 1 || used > 20) throw new Error("Invalid daily quota response");
  } catch {
    // Fail closed: if the shared counter is unavailable, do not risk unmetered AI usage.
    return res.status(503).json({ error: "Daily usage protection is temporarily unavailable. Please try again later." });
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