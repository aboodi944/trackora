// Builds the production rules: the tracked 1.x rules unchanged, plus the 2.0 trackoraV2 policy.
// 2.0 helpers are renamed with a v2 prefix so they never shadow the 1.x helpers.
import { readFileSync, writeFileSync } from 'node:fs';
import { rules as v2 } from './rules-v2.mjs';

const [, , legacyPath, outPath] = process.argv;
const legacy = readFileSync(legacyPath, 'utf8');
const body = v2.slice(v2.indexOf('match /databases/{database}/documents {') + 'match /databases/{database}/documents {'.length,
  v2.lastIndexOf('}', v2.lastIndexOf('}') - 1)).trimEnd();
const names = [...body.matchAll(/function\s+([A-Za-z0-9_]+)\s*\(/g)].map(m => m[1]);
let renamed = body;
for (const name of [...new Set(names)].sort((a, b) => b.length - a.length)) {
  renamed = renamed.replace(new RegExp(`\\b${name}\\s*\\(`, 'g'), `v2_${name}(`);
}
const close = legacy.lastIndexOf('}', legacy.lastIndexOf('}') - 1);
const merged = legacy.slice(0, close).trimEnd() + '\n\n    // ---- Trackora 2.0 (generated from native-android/firestore-check/rules-v2.mjs) ----\n'
  + renamed.split('\n').map(l => l.replace(/^  /, '')).join('\n') + '\n  }\n}\n';
if (!merged.includes('match /trackoraV2/{userId}')) throw new Error('2.0 block missing');
writeFileSync(outPath, merged);
console.log(`merged ${names.length} 2.0 helpers into ${outPath}`);
