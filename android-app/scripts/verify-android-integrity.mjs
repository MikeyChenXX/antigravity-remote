#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const appDir = path.resolve(__dirname, '../app/src/main');
const testDir = path.resolve(__dirname, '../app/src/test');
const javaDir = path.join(appDir, 'java/com/jiannuoc/antigravityremote');
const resDir = path.join(appDir, 'res');

const args = process.argv.slice(2);
const phaseArg = args.find((a) => a.startsWith('--phase='))?.split('=')[1] || 'all';

const errors = [];
const warnings = [];

function walk(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) walk(full, out);
    else out.push(full);
  }
  return out;
}

function checkXmlWellFormed(filePath, content) {
  // Basic structural XML validation: balanced tags, valid XML declaration, no unescaped &
  const stripped = content
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<\?[\s\S]*?\?>/g, '');
  if (/(^|[^&])&(?!(amp|lt|gt|quot|apos|#\d+|#x[0-9a-fA-F]+);)/.test(stripped)) {
    errors.push(`XML unescaped '&' in ${path.relative(appDir, filePath)}`);
  }
  const tagRe = /<\/?([a-zA-Z_][\w.:-]*)(\s[^<>]*?)?(\/?)>/g;
  const stack = [];
  let m;
  while ((m = tagRe.exec(stripped)) !== null) {
    const full = m[0];
    const tag = m[1];
    const selfClosing = m[3] === '/';
    if (full.startsWith('</')) {
      if (stack.length === 0 || stack[stack.length - 1] !== tag) {
        errors.push(`XML mismatched closing tag </${tag}> in ${path.relative(appDir, filePath)}`);
        return;
      }
      stack.pop();
    } else if (!selfClosing) {
      stack.push(tag);
    }
  }
  if (stack.length > 0) {
    errors.push(`XML unclosed tag(s) [${stack.join(', ')}] in ${path.relative(appDir, filePath)}`);
  }
}

// 1. Collect all resources
const resColors = new Set();
const resStrings = new Set();
const resStyles = new Set();
const resDrawables = new Set();
const resMipmaps = new Set();
const resLayouts = new Set();
const resFonts = new Set();
const resIds = new Set();

const allXmlFiles = walk(resDir).filter((f) => f.endsWith('.xml'));
allXmlFiles.push(path.join(appDir, 'AndroidManifest.xml'));

for (const f of allXmlFiles) {
  if (!fs.existsSync(f)) continue;
  const text = fs.readFileSync(f, 'utf8');
  checkXmlWellFormed(f, text);
  const rel = path.relative(resDir, f).replace(/\\/g, '/');
  const base = path.basename(f, '.xml');
  if (rel.startsWith('drawable')) resDrawables.add(base);
  if (rel.startsWith('mipmap')) resMipmaps.add(base);
  if (rel.startsWith('layout')) resLayouts.add(base);
  if (rel.startsWith('font/')) resFonts.add(base);

  if (rel.startsWith('values/')) {
    for (const m of text.matchAll(/<color\s+name="([^"]+)"/g)) resColors.add(m[1]);
    for (const m of text.matchAll(/<string\s+name="([^"]+)"/g)) resStrings.add(m[1]);
    for (const m of text.matchAll(/<style\s+name="([^"]+)"/g)) resStyles.add(m[1]);
  }
  for (const m of text.matchAll(/android:id="@\+id\/([^"]+)"/g)) resIds.add(m[1]);
}

// Also collect non-XML drawables & TTF fonts
for (const f of walk(resDir)) {
  const rel = path.relative(resDir, f).replace(/\\/g, '/');
  const ext = path.extname(f).toLowerCase();
  const base = path.basename(f, ext);
  if (rel.startsWith('drawable') && (ext === '.png' || ext === '.webp' || ext === '.jpg')) {
    resDrawables.add(base);
  }
  if (rel.startsWith('font/') && (ext === '.ttf' || ext === '.otf')) {
    resFonts.add(base);
    if (!/^[a-z0-9_]+$/.test(base)) {
      errors.push(`Invalid Android font resource name: ${rel}`);
    }
    const buf = fs.readFileSync(f);
    if (buf.length < 1024) {
      errors.push(`Font file too small/corrupt: ${rel} (${buf.length} bytes)`);
    } else {
      const magic = buf.subarray(0, 4).toString('hex');
      const isTtf = magic === '00010000' || magic === '4f54544f' || magic === '74727565';
      if (!isTtf) {
        errors.push(`Invalid TTF/OTF header (${magic}) in ${rel}`);
      }
    }
  }
}

// 2. Resource checks
function checkResources() {
  const requiredFonts = [
    'inter_regular',
    'inter_medium',
    'inter_semibold',
    'inter_bold',
    'jetbrains_mono_regular',
    'jetbrains_mono_medium',
    'inter_sans',
    'jetbrains_mono',
  ];
  for (const rf of requiredFonts) {
    if (!resFonts.has(rf)) errors.push(`Missing required font resource: res/font/${rf}`);
  }

  const colorsXml = path.join(resDir, 'values/colors.xml');
  if (fs.existsSync(colorsXml)) {
    const cText = fs.readFileSync(colorsXml, 'utf8');
    if (/#2563EB/i.test(cText)) {
      errors.push('Legacy high-saturation blue #2563EB still present in colors.xml');
    }
  }

  const manifestText = fs.readFileSync(path.join(appDir, 'AndroidManifest.xml'), 'utf8');
  if (manifestText.includes('PhaseOneActivity')) {
    errors.push('PhaseOneActivity still registered in AndroidManifest.xml');
  }

  // Verify XML cross-references (@color/, @drawable/, @font/, @string/)
  for (const f of allXmlFiles) {
    if (!fs.existsSync(f)) continue;
    const text = fs.readFileSync(f, 'utf8');
    const rel = path.relative(appDir, f).replace(/\\/g, '/');
    for (const m of text.matchAll(/@color\/([a-zA-Z0-9_]+)/g)) {
      if (!resColors.has(m[1])) errors.push(`Unresolved @color/${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/@drawable\/([a-zA-Z0-9_]+)/g)) {
      if (!resDrawables.has(m[1])) errors.push(`Unresolved @drawable/${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/@font\/([a-zA-Z0-9_]+)/g)) {
      if (!resFonts.has(m[1])) errors.push(`Unresolved @font/${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/@string\/([a-zA-Z0-9_]+)/g)) {
      if (!resStrings.has(m[1])) errors.push(`Unresolved @string/${m[1]} in ${rel}`);
    }
  }
}

// 3. Kotlin checks
function checkKotlin({ strictLegacyRemoval = false } = {}) {
  const ktFiles = walk(javaDir).filter((f) => f.endsWith('.kt'));
  const testKtFiles = walk(testDir).filter((f) => f.endsWith('.kt'));
  const allKt = [...ktFiles, ...testKtFiles];

  const bannedLegacyClasses = [
    'HeadlessDesktopWebContainer',
    'AgyWebBridge',
    'PhaseOneActivity',
    'PhaseOneAdapters',
  ];
  const skipLegacyInPhase = !strictLegacyRemoval
    ? new Set([...bannedLegacyClasses.map((c) => `${c}.kt`), 'MainActivity.kt'])
    : new Set();
  const bannedIconsRe = /"[☰◫⋯▸▾✕]"/;

  for (const f of allKt) {
    if (skipLegacyInPhase.has(path.basename(f))) continue;
    const rel = path.relative(path.resolve(__dirname, '..'), f).replace(/\\/g, '/');
    const text = fs.readFileSync(f, 'utf8');
    const isMainSrc = f.startsWith(javaDir);

    if (!text.startsWith('package com.jiannuoc.antigravityremote')) {
      errors.push(`Invalid or missing package header in ${rel}`);
    }

    // Check brace/paren balance ignoring strings and comments
    let braces = 0;
    let parens = 0;
    let inLineComment = false;
    let inBlockComment = false;
    let inString = false;
    let inTripleString = false;
    let inChar = false;
    for (let i = 0; i < text.length; i++) {
      const c = text[i];
      const next = text[i + 1] || '';
      const next3 = text.slice(i, i + 3);
      if (inLineComment) {
        if (c === '\n') inLineComment = false;
        continue;
      }
      if (inBlockComment) {
        if (c === '*' && next === '/') {
          inBlockComment = false;
          i++;
        }
        continue;
      }
      if (inTripleString) {
        if (next3 === '"""') {
          inTripleString = false;
          i += 2;
        }
        continue;
      }
      if (inString) {
        if (c === '\\') {
          i++;
          continue;
        }
        if (c === '"') inString = false;
        continue;
      }
      if (inChar) {
        if (c === '\\') {
          i++;
          continue;
        }
        if (c === "'") inChar = false;
        continue;
      }
      if (c === '/' && next === '/') {
        inLineComment = true;
        i++;
        continue;
      }
      if (c === '/' && next === '*') {
        inBlockComment = true;
        i++;
        continue;
      }
      if (next3 === '"""') {
        inTripleString = true;
        i += 2;
        continue;
      }
      if (c === '"') {
        inString = true;
        continue;
      }
      if (c === "'") {
        inChar = true;
        continue;
      }
      if (c === '{') braces++;
      else if (c === '}') braces--;
      else if (c === '(') parens++;
      else if (c === ')') parens--;
      if (braces < 0) {
        errors.push(`Negative brace depth in ${rel}`);
        break;
      }
      if (parens < 0) {
        errors.push(`Negative paren depth in ${rel}`);
        break;
      }
    }
    if (braces !== 0) errors.push(`Unbalanced braces (${braces}) in ${rel}`);
    if (parens !== 0) errors.push(`Unbalanced parens (${parens}) in ${rel}`);

    if (!isMainSrc) continue;

    // Check local app R.* references (skip qualified library refs like com.google.android.material.R.id.*)
    for (const m of text.matchAll(/(?<![.\w])R\.id\.([a-zA-Z0-9_]+)/g)) {
      if (!resIds.has(m[1])) errors.push(`Unresolved R.id.${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/(?<![.\w])R\.color\.([a-zA-Z0-9_]+)/g)) {
      if (!resColors.has(m[1])) errors.push(`Unresolved R.color.${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/(?<![.\w])R\.drawable\.([a-zA-Z0-9_]+)/g)) {
      if (!resDrawables.has(m[1])) errors.push(`Unresolved R.drawable.${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/(?<![.\w])R\.font\.([a-zA-Z0-9_]+)/g)) {
      if (!resFonts.has(m[1])) errors.push(`Unresolved R.font.${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/(?<![.\w])R\.layout\.([a-zA-Z0-9_]+)/g)) {
      if (!resLayouts.has(m[1])) errors.push(`Unresolved R.layout.${m[1]} in ${rel}`);
    }
    for (const m of text.matchAll(/(?<![.\w])R\.string\.([a-zA-Z0-9_]+)/g)) {
      if (!resStrings.has(m[1])) errors.push(`Unresolved R.string.${m[1]} in ${rel}`);
    }

    if (strictLegacyRemoval) {
      for (const banned of bannedLegacyClasses) {
        if (text.includes(banned)) {
          errors.push(`Residual reference to deleted class ${banned} in ${rel}`);
        }
      }
      if (bannedIconsRe.test(text)) {
        errors.push(`Banned Unicode substitute icon literal found in ${rel}`);
      }
      if (/#2563EB/i.test(text)) {
        errors.push(`Legacy blue hex #2563EB found in ${rel}`);
      }
      if (/\bsingleLine\s*=/.test(text)) {
        errors.push(`Unresolved synthetic EditText/TextView property 'singleLine =' (use setSingleLine(true)) in ${rel}`);
      }
      if (path.basename(f) === 'MarkdownView.kt' && /(?<![.\w])color\(\s*context\s*,/.test(text)) {
        errors.push(`Wrong 2-arg call color(context, ...) on 1-arg MarkdownView.color(resId) in ${rel}`);
      }
    }
  }

  if (strictLegacyRemoval) {
    for (const banned of bannedLegacyClasses) {
      if (fs.existsSync(path.join(javaDir, `${banned}.kt`))) {
        errors.push(`Legacy file still exists: ${banned}.kt`);
      }
    }
    const mainKt = path.join(javaDir, 'MainActivity.kt');
    if (fs.existsSync(mainKt)) {
      const lineCount = fs.readFileSync(mainKt, 'utf8').split('\n').length;
      if (lineCount > 650) {
        errors.push(`MainActivity.kt exceeds 650 lines (${lineCount} lines)`);
      }
    }
  }
}

// 4. Verify ConnectRPC method names against proto_surface.json if available
function checkRpcContracts() {
  const surfacePath =
    'C:\\Users\\陈荐锘\\.gemini\\antigravity\\brain\\3595c31e-5863-4a0c-b951-98380c1eb293\\scratch\\proto_surface.json';
  if (!fs.existsSync(surfacePath)) {
    warnings.push('proto_surface.json not found; skipping RPC surface check');
    return;
  }
  const surface = JSON.parse(fs.readFileSync(surfacePath, 'utf8'));
  const lsSvc = surface.services?.['exa.language_server_pb.LanguageServerService'] || {};
  const methodsRaw = lsSvc.methods || lsSvc;
  const validRpcs = new Set(
    Array.isArray(methodsRaw) ? methodsRaw.map((r) => r.name || r) : Object.keys(methodsRaw)
  );
  const rpcFiles = ['AgyApiClient.kt', 'LsRpcClient.kt'].map((n) => path.join(javaDir, n));
  const httpVerbs = new Set(['GET', 'POST', 'PUT', 'DELETE', 'PATCH', 'HEAD']);
  const calledRpcs = new Set();
  for (const f of rpcFiles) {
    if (!fs.existsSync(f)) continue;
    const text = fs.readFileSync(f, 'utf8');
    for (const m of text.matchAll(/callConnectRpc\(\s*state\s*,\s*"([A-Z][A-Za-z0-9]+)"/g)) {
      if (!httpVerbs.has(m[1])) calledRpcs.add(m[1]);
    }
    for (const m of text.matchAll(/method\s*=\s*"([A-Z][A-Za-z0-9]+)"/g)) {
      if (!httpVerbs.has(m[1])) calledRpcs.add(m[1]);
    }
  }
  for (const rpc of calledRpcs) {
    if (!validRpcs.has(rpc)) {
      errors.push(`Unknown ConnectRPC method not in LanguageServerService proto: ${rpc}`);
    }
  }
  console.log(`Checked ${calledRpcs.size} ConnectRPC method(s) against ${validRpcs.size} proto RPCs.`);
}

if (phaseArg === 'resources') {
  checkResources();
} else if (phaseArg === 'protocol') {
  checkResources();
  checkRpcContracts();
} else if (phaseArg === 'domain' || phaseArg === 'ui-core' || phaseArg === 'chrome' || phaseArg === 'sheets') {
  checkResources();
  checkRpcContracts();
  checkKotlin({ strictLegacyRemoval: false });
} else {
  checkResources();
  checkRpcContracts();
  checkKotlin({ strictLegacyRemoval: true });
}

if (warnings.length > 0) {
  console.log('WARNINGS:');
  for (const w of warnings) console.log(`  [WARN] ${w}`);
}
if (errors.length > 0) {
  console.error(`FAILED (${errors.length} error(s)):`);
  for (const e of errors) console.error(`  [ERR] ${e}`);
  process.exit(1);
}
console.log(
  `PASS (phase=${phaseArg}): ${resDrawables.size} drawables, ${resColors.size} colors, ${resFonts.size} fonts, ${resIds.size} view IDs verified.`
);
