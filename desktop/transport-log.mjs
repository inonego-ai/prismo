import { appendFile, mkdir, rename, rm, stat } from "node:fs/promises";
import { join } from "node:path";
import { app } from "electron";

const MAX_BYTES = 512 * 1024;
const KNOWN_ERRORS = new Map([
  ["Connection timed out", "ConnectionTimeout"],
  ["Response transfer stalled", "ResponseStall"],
  ["Response transfer cancelled", "ResponseCancelled"],
  ["Invalid request", "InvalidRequest"],
  ["Invalid response size", "InvalidResponseSize"],
  ["Incomplete response", "IncompleteResponse"],
  ["Response too large", "ResponseTooLarge"]
]);
let writes = Promise.resolve();

// Keep only fixed event labels, error types and the reason words of native errors:
// never store addresses, peer IDs, tokens or paths.
function record(stage, kind = "") {
  const line = new Date().toISOString() + " " + stage + (kind ? " " + kind : "") + "\n";
  const directory = app.getPath("userData");
  writes = writes.then(async () => {
    await mkdir(directory, { recursive: true });
    const file = join(directory, "transport.log");
    const size = (await stat(file).catch(() => ({ size: 0 }))).size;
    if (size >= MAX_BYTES) {
      await rm(file + ".old", { force: true });
      await rename(file, file + ".old");
    }
    await appendFile(file, line, { encoding: "utf8", mode: 0o600 });
  }).catch(error => {
    console.warn("Prismo transport log unavailable:", error?.name ?? "Error");
  });
}

export function flushTransportLog() {
  return writes;
}

export function logTransportEvent(stage) {
  record(stage);
}

// Native Iroh failures all share one name and code; only their message tells them
// apart. Keep only its plain words and short numbers; addresses, identities, paths
// and tokens do not have that shape.
function nativeReason(error) {
  if (error?.code !== "GenericFailure" || typeof error.message !== "string") return "";
  return error.message.split(/[\s(){}\[\],;"]+/)
    .map(word => word.replace(/^[.:']+|[.:']+$/g, ""))
    .filter(word => /^(?:[A-Za-z][A-Za-z']{0,23}|\d{1,3})$/.test(word))
    .join(" ").slice(0, 160);
}

export function logTransportFailure(stage, error) {
  const candidate = error instanceof Error ? error.name : typeof error;
  const type = /^[A-Za-z][A-Za-z0-9_]{0,47}$/.test(candidate) ? candidate : "Error";
  const known = KNOWN_ERRORS.get(error?.message);
  const kind = known ?? type;
  const code = typeof error?.code === "string" && /^[A-Z0-9_]{1,40}$/.test(error.code)
    ? " " + error.code : "";
  const reason = known ? "" : nativeReason(error);
  const detail = kind + code + (reason ? " " + reason : "");
  console.warn("Prismo Iroh", stage, detail);
  record(stage, detail);
}
