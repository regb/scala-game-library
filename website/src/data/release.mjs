import pins from './starter.json' with { type: 'json' };
export { pins };
// Set this to the shared SGL and starter tag once both repositories publish it.
export const releaseTag = null;
export const version = releaseTag ?? 'pre-0.1';
export const ref = releaseTag ?? 'master';
export const repo = 'https://github.com/regb/scala-game-library';
const starter = 'https://github.com/regb/sgl-starter-project';
export const starterUrl = releaseTag ? `${starter}/tree/${releaseTag}` : `${starter}/tree/${pins.starter}`;
export const starterArchive = `${starter}/archive/${releaseTag ?? pins.starter}.tar.gz`;
export const skillUrl = `${repo}/blob/${ref}/skills/sgl/SKILL.md`;
