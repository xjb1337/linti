import fs from "node:fs";
import path from "node:path";

const dir = "app/src/main/assets/web";
const forbidden = /\b(innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval|new\s+Function)\b/;

function stripComments(src) {
  let out = "", i = 0, n = src.length, state = "code", prevSig = "";
  const regexPrev = new Set(["", "(", "[", "{", ",", ";", ":", "=", "!", "&", "|", "?", "+", "-", "*", "/", "%", "~", "^", "<", ">"]);
  while (i < n) {
    const ch = src[i], next = src[i + 1];
    if (state === "code") {
      if (ch === "/" && next === "/") { state = "line"; i += 2; continue; }
      if (ch === "/" && next === "*") { state = "block"; i += 2; continue; }
      if (ch === "'") { state = "single"; out += ch; i++; continue; }
      if (ch === "\"") { state = "double"; out += ch; i++; continue; }
      if (ch === "`") { state = "template"; out += ch; i++; continue; }
      if (ch === "/" && regexPrev.has(prevSig)) { state = "regex"; out += ch; i++; continue; }
      out += ch;
      if (!/\s/.test(ch)) prevSig = ch;
      i++;
    } else if (state === "line") {
      if (ch === "\n") { state = "code"; out += "\n"; }
      i++;
    } else if (state === "block") {
      if (ch === "*" && next === "/") { state = "code"; i += 2; continue; }
      if (ch === "\n") out += "\n";
      i++;
    } else if (state === "regex") {
      out += ch;
      if (ch === "\\") { out += src[i + 1] ?? ""; i += 2; continue; }
      if (ch === "[") { state = "regexClass"; i++; continue; }
      if (ch === "/") { state = "code"; prevSig = "/"; i++; continue; }
      i++;
    } else if (state === "regexClass") {
      out += ch;
      if (ch === "\\") { out += src[i + 1] ?? ""; i += 2; continue; }
      if (ch === "]") { state = "regex"; }
      i++;
    } else {
      out += ch;
      if (ch === "\\") { out += src[i + 1] ?? ""; i += 2; continue; }
      if ((state === "single" && ch === "'") || (state === "double" && ch === "\"") || (state === "template" && ch === "`")) {
        state = "code";
        prevSig = ch;
      }
      i++;
    }
  }
  return out;
}

let failed = false;
for (const name of fs.readdirSync(dir).filter(f => f.endsWith(".js")).sort()) {
  const file = path.join(dir, name);
  const cleaned = stripComments(fs.readFileSync(file, "utf8"));
  cleaned.split("\n").forEach((line, idx) => {
    if (forbidden.test(line)) {
      console.error(`${file}:${idx + 1}: forbidden API: ${line.trim()}`);
      failed = true;
    }
  });
}
if (failed) process.exit(1);
