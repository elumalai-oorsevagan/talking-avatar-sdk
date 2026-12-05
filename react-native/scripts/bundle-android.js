#!/usr/bin/env node
/*
 * Copies the SDK's published Maven artifacts (from ../build/repo, written by
 * `./gradlew publishAllPublicationsToLocalRepository`) into android/maven, so the npm package carries
 * the native SDK and React Native apps need no extra Maven repository or token.
 *   node scripts/bundle-android.js [--version 0.1.0]
 */
const fs = require('fs');
const path = require('path');

const pkgDir = path.resolve(__dirname, '..');
const repo = path.resolve(pkgDir, '..', 'build', 'repo');
const group = path.join('io', 'github', 'elumalai-oorsevagan');
const modules = ['avatar-core', 'avatar-ui', 'avatar-audio', 'avatar-renderer-filament', 'talkingavatar', 'talkingavatar-bom'];
const argIdx = process.argv.indexOf('--version');
const version = argIdx > 0 ? process.argv[argIdx + 1] : require(path.join(pkgDir, 'package.json')).version;
const out = path.join(pkgDir, 'android', 'maven');

fs.rmSync(out, { recursive: true, force: true });
for (const m of modules) {
  const src = path.join(repo, group, m, version);
  if (!fs.existsSync(src)) {
    console.error(`Missing ${src}. Run ./gradlew publishAllPublicationsToLocalRepository -PSDK_VERSION=${version} in the SDK root first.`);
    process.exit(1);
  }
  const dst = path.join(out, group, m, version);
  fs.mkdirSync(dst, { recursive: true });
  for (const f of fs.readdirSync(src)) {
    // Keep artifacts, POMs, module metadata and signatures; skip checksums of checksums and sources/javadoc (size).
    if (/(-sources|-javadoc)\.jar/.test(f)) continue;
    fs.copyFileSync(path.join(src, f), path.join(dst, f));
  }
  const meta = path.join(repo, group, m, 'maven-metadata.xml');
  if (fs.existsSync(meta)) fs.copyFileSync(meta, path.join(out, group, m, 'maven-metadata.xml'));
}
fs.writeFileSync(path.join(out, 'VERSION'), version + '\n');
console.log(`Bundled TalkingAvatarSDK ${version} into ${path.relative(process.cwd(), out)}`);
