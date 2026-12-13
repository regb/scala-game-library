import guide from '../data/start.md.txt?raw';
import { pins, ref, version, starterArchive } from '../data/release.mjs';

export function GET() {
  return new Response(guide
    .replaceAll('{{sgl}}', pins.sgl)
    .replaceAll('{{version}}', version)
    .replaceAll('{{ref}}', ref)
    .replaceAll('{{starterArchive}}', starterArchive),
    { headers: { 'Content-Type': 'text/markdown; charset=utf-8' } });
}
