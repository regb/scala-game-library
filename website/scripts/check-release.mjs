// Run after the static build. A release requires matching tags in both repositories.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { beaconRevision, beaconSource } from '../src/data/playtests.mjs';
import { pins, version, releaseTag, starterArchive, starterUrl, skillUrl } from '../src/data/release.mjs';

const guide = readFileSync('dist/start.md', 'utf8');
const index = readFileSync('dist/llms.txt', 'utf8');
assert(!guide.includes('{{'), 'Unresolved placeholder in start.md');
assert(guide.includes(`SGL ${version}`) && guide.includes(starterArchive), 'Wrong starter in start.md');
assert(index.includes(starterUrl) && index.includes(skillUrl), 'Mismatched agent links in llms.txt');

assert(guide.includes(pins.sgl) && index.includes(pins.sgl), "Agent guides must identify the tested library");

if (releaseTag) {
  const commit = execFileSync('git', ['rev-parse', '--verify', `refs/tags/${releaseTag}^{commit}`], { encoding: 'utf8' }).trim();
  const moduleUrl = `https://raw.githubusercontent.com/regb/sgl-starter-project/refs/tags/${releaseTag}/MODULE.bazel`;
  const response = await fetch(moduleUrl, { signal: AbortSignal.timeout(15000) });
  assert(response.ok, `Cannot read the tagged starter at ${moduleUrl} (${response.status})`);
  const module = await response.text();
  const pin = module.match(/git_override\(\s*module_name\s*=\s*"sgl\.bzl",\s*commit\s*=\s*"([a-f0-9]+)"/);
  assert.equal(pin?.[1], commit, 'The tagged starter must pin the published SGL commit');
  assert.equal(commit, pins.sgl, "Refresh the archive test map for this release");
}

const beacon = readFileSync('dist/examples/beacon-run/index.html', 'utf8');
assert.match(beaconRevision, /^[a-f0-9]{40}$/, 'Build the website with the Beacon Run history available');
assert(beacon.includes(beaconSource), 'Check the Beacon Run source link');
assert(beacon.includes(`at ${beaconRevision}, run tools/test-beacon`), 'Check the Beacon Run starter prompt');
