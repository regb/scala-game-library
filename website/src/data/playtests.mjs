import { spawnSync } from 'node:child_process';
import { pins, repo } from './release.mjs';

// Anchor the experiment to the commit that introduced the runner. Resolve it
// in the site's full checkout so a squash merge never links to a private SHA.
const history = spawnSync('git', [
  'log', '-1', '--format=%H', '--diff-filter=A', '--', ':/examples/beacon-run/BeaconPlay.scala',
], { encoding: 'utf8' });
export const beaconRevision = history.stdout?.trim() || process.env.GITHUB_SHA || 'master';
export const beaconSource = `${repo}/tree/${beaconRevision}/examples/beacon-run`;
export const beaconPrompt = `In a fresh clone of ${repo} at ${beaconRevision}, run tools/test-beacon. In examples/beacon-run/Beacon.scala try required = 1. Show the first pickup failure from BeaconSuite.scala. Restore 2, rerun and show the new one.png and two.png. Keep movement unchanged.`;
export const coinTest = 'bazel test //:game_test --nocache_test_results --test_output=all --nozip_undeclared_test_outputs';
export const coinPrompt = `Follow https://libsgl.com/start.md through setup in a fresh folder. Keep Coin Dash at starter ${pins.starter}. In game/Game.scala try awarding two points per coin. Run ${coinTest}. Show which check in test/GameTest.scala fails. Restore one point, rerun and report the score and number of passing cases.`;
