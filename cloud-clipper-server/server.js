const express = require("express");
const helmet = require("helmet");
const crypto = require("crypto");
const fs = require("fs");
const path = require("path");
const os = require("os");
const dns = require("dns").promises;
const net = require("net");
const { execFile } = require("child_process");
const { promisify } = require("util");

const execFileAsync = promisify(execFile);

const app = express();
const PORT = parseInt(process.env.PORT || "10000", 10);
const API_TOKEN = (process.env.CLIPPER_API_TOKEN || "").trim();
const CLIPS_DIR = path.resolve(os.tmpdir(), "vnix_cloud_clips");
const CLIP_TTL_MS = 30 * 60 * 1000;
const MAX_DURATION_SEC = 180;
const MIN_DURATION_SEC = 5;

fs.mkdirSync(CLIPS_DIR, { recursive: true });

app.use(helmet());
app.use(express.json({ limit: "16kb" }));

function timingSafeEquals(a, b) {
  const bufA = Buffer.from(String(a), "utf8");
  const bufB = Buffer.from(String(b), "utf8");
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function requireAuth(req, res, next) {
  if (!API_TOKEN) return next();
  const header = req.headers.authorization || "";
  const prefix = "Bearer ";
  if (!header.startsWith(prefix)) {
    return res.status(401).json({ ok: false, error: "Token de acesso ausente." });
  }
  const token = header.slice(prefix.length).trim();
  if (!timingSafeEquals(token, API_TOKEN)) {
    return res.status(403).json({ ok: false, error: "Token de acesso inválido." });
  }
  return next();
}

function isPrivateIp(ip) {
  if (!ip) return true;
  if (net.isIPv4(ip)) {
    const parts = ip.split(".").map((n) => parseInt(n, 10));
    if (parts.length !== 4 || parts.some((n) => Number.isNaN(n))) return true;
    const [a, b] = parts;
    if (a === 0 || a === 10 || a === 127) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
    if (a >= 224) return true;
    return false;
  }
  if (net.isIPv6(ip)) {
    const norm = ip.toLowerCase();
    if (norm === "::1" || norm === "::") return true;
    if (norm.startsWith("fc") || norm.startsWith("fd") || norm.startsWith("fe80")) return true;
    if (norm.startsWith("::ffff:")) {
      return isPrivateIp(norm.slice("::ffff:".length));
    }
    return false;
  }
  return true;
}

async function validateExternalHttpUrl(rawUrl) {
  if (typeof rawUrl !== "string") {
    throw new Error("URL inválida.");
  }
  const trimmed = rawUrl.trim();
  if (!trimmed || trimmed.length > 2048) {
    throw new Error("URL vazia ou longa demais.");
  }
  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error("Formato de link inválido.");
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    throw new Error("Apenas links http:// ou https:// são permitidos.");
  }
  const host = (parsed.hostname || "").toLowerCase();
  if (!host || host === "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
    throw new Error("Host não permitido.");
  }
  if (net.isIP(host)) {
    if (isPrivateIp(host)) {
      throw new Error("Endereço IP privado não permitido.");
    }
    return parsed.toString();
  }
  let records;
  try {
    records = await dns.lookup(host, { all: true });
  } catch {
    throw new Error("Não foi possível resolver o domínio do link.");
  }
  if (!records || records.length === 0 || records.some((r) => isPrivateIp(r.address))) {
    throw new Error("Destino de rede não permitido.");
  }
  return parsed.toString();
}

function parseStartSeconds(input) {
  if (typeof input === "number" && Number.isFinite(input)) {
    return Math.max(0, Math.floor(input));
  }
  if (typeof input !== "string") return 0;
  const cleaned = input.trim();
  if (!cleaned) return 0;
  if (/^\d+(\.\d+)?$/.test(cleaned)) {
    return Math.max(0, Math.floor(parseFloat(cleaned)));
  }
  const parts = cleaned.split(":").map((p) => p.trim());
  if (parts.length < 2 || parts.length > 3 || parts.some((p) => !/^\d+$/.test(p))) {
    throw new Error("Tempo inicial inválido. Use segundos (ex: 90) ou MM:SS / HH:MM:SS.");
  }
  if (parts.length === 2) {
    return parseInt(parts[0], 10) * 60 + parseInt(parts[1], 10);
  }
  return parseInt(parts[0], 10) * 3600 + parseInt(parts[1], 10) * 60 + parseInt(parts[2], 10);
}

function formatHms(totalSec) {
  const s = Math.max(0, Math.floor(totalSec));
  const hrs = Math.floor(s / 3600);
  const mins = Math.floor((s % 3600) / 60);
  const secs = s % 60;
  return [hrs, mins, secs].map((n) => String(n).padStart(2, "0")).join(":");
}

async function resolveWithYtDlp(targetUrl) {
  const args = [
    "--no-playlist",
    "--no-warnings",
    "--dump-single-json",
    "-f",
    "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/best[height<=1080]/best",
    targetUrl
  ];
  const { stdout } = await execFileAsync("yt-dlp", args, {
    timeout: 45_000,
    maxBuffer: 8 * 1024 * 1024,
    shell: false
  });
  const info = JSON.parse(stdout);
  let directUrl = info.url || null;
  let audioUrl = null;

  if (!directUrl && Array.isArray(info.requested_formats) && info.requested_formats.length > 0) {
    const vFmt = info.requested_formats.find((f) => f.vcodec && f.vcodec !== "none") || info.requested_formats[0];
    const aFmt = info.requested_formats.find((f) => f.acodec && f.acodec !== "none" && (!f.vcodec || f.vcodec === "none"));
    directUrl = vFmt ? vFmt.url : null;
    audioUrl = aFmt ? aFmt.url : null;
  }

  if (!directUrl) {
    throw new Error("Não foi possível extrair o fluxo de vídeo desse link.");
  }

  return {
    title: String(info.title || "Live Clipe").slice(0, 80),
    streamUrl: directUrl,
    audioUrl,
    durationSec: typeof info.duration === "number" ? info.duration : 0,
    width: typeof info.width === "number" ? info.width : 1280,
    height: typeof info.height === "number" ? info.height : 720,
    isLive: Boolean(info.is_live)
  };
}

function cleanupExpiredClips() {
  const now = Date.now();
  fs.readdir(CLIPS_DIR, (err, files) => {
    if (err || !files) return;
    for (const file of files) {
      const fullPath = path.resolve(CLIPS_DIR, file);
      if (!fullPath.startsWith(CLIPS_DIR + path.sep)) continue;
      fs.stat(fullPath, (statErr, stat) => {
        if (!statErr && now - stat.mtimeMs > CLIP_TTL_MS) {
          fs.unlink(fullPath, () => {});
        }
      });
    }
  });
}

setInterval(cleanupExpiredClips, 5 * 60 * 1000).unref();

app.get("/health", (_req, res) => {
  res.json({ ok: true, service: "vnix-cloud-clipper", maxDurationSec: MAX_DURATION_SEC });
});

app.post("/api/resolve", requireAuth, async (req, res) => {
  try {
    const safeUrl = await validateExternalHttpUrl(req.body?.url);
    const resolved = await resolveWithYtDlp(safeUrl);
    res.json({
      ok: true,
      title: resolved.title,
      streamUrl: resolved.streamUrl,
      durationSec: resolved.durationSec,
      width: resolved.width,
      height: resolved.height,
      isLive: resolved.isLive
    });
  } catch (err) {
    res.status(400).json({ ok: false, error: err.message || "Falha ao resolver link." });
  }
});

app.post("/api/clip", requireAuth, async (req, res) => {
  const clipId = crypto.randomBytes(8).toString("hex");
  const outPath = path.resolve(CLIPS_DIR, `${clipId}.mp4`);
  if (!outPath.startsWith(CLIPS_DIR + path.sep)) {
    return res.status(400).json({ ok: false, error: "Caminho inválido." });
  }

  try {
    const safeUrl = await validateExternalHttpUrl(req.body?.url);
    const startSec = parseStartSeconds(req.body?.startTime ?? 0);
    const reqDur = Number(req.body?.durationSec ?? 30);
    const durationSec = Math.max(
      MIN_DURATION_SEC,
      Math.min(MAX_DURATION_SEC, Number.isFinite(reqDur) ? Math.round(reqDur) : 30)
    );

    const resolved = await resolveWithYtDlp(safeUrl);
    await validateExternalHttpUrl(resolved.streamUrl);
    if (resolved.audioUrl) {
      await validateExternalHttpUrl(resolved.audioUrl);
    }

    const startArg = formatHms(startSec);
    const durArg = String(durationSec);

    const ffArgs = ["-y", "-hide_banner", "-loglevel", "error", "-ss", startArg, "-i", resolved.streamUrl];
    if (resolved.audioUrl) {
      ffArgs.push("-ss", startArg, "-i", resolved.audioUrl);
      ffArgs.push("-map", "0:v:0", "-map", "1:a:0?");
    }
    ffArgs.push(
      "-t",
      durArg,
      "-c:v",
      "libx264",
      "-preset",
      "veryfast",
      "-crf",
      "22",
      "-c:a",
      "aac",
      "-b:a",
      "128k",
      "-movflags",
      "+faststart",
      outPath
    );

    await execFileAsync("ffmpeg", ffArgs, {
      timeout: 120_000,
      maxBuffer: 4 * 1024 * 1024,
      shell: false
    });

    const stat = await fs.promises.stat(outPath);
    if (!stat.size) {
      throw new Error("Arquivo cortado ficou vazio.");
    }

    res.json({
      ok: true,
      clipId,
      title: resolved.title,
      durationSec,
      sizeBytes: stat.size,
      downloadPath: `/clips/${clipId}.mp4`
    });
  } catch (err) {
    fs.unlink(outPath, () => {});
    res.status(400).json({ ok: false, error: err.message || "Falha ao cortar trecho na nuvem." });
  }
});

app.get("/clips/:file", requireAuth, (req, res) => {
  const fileName = String(req.params.file || "");
  if (!/^[a-f0-9]{16}\.mp4$/.test(fileName)) {
    return res.status(400).json({ ok: false, error: "ID de clipe inválido." });
  }
  const targetPath = path.resolve(CLIPS_DIR, fileName);
  if (!targetPath.startsWith(CLIPS_DIR + path.sep)) {
    return res.status(403).json({ ok: false, error: "Acesso negado." });
  }
  if (!fs.existsSync(targetPath)) {
    return res.status(404).json({ ok: false, error: "Clipe expirado ou não encontrado." });
  }
  return res.download(targetPath, fileName);
});

app.listen(PORT, () => {
  console.log(`VNIX Cloud Clipper listening on port ${PORT}`);
});
