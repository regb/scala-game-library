// Adds search engine metadata to the generated Scaladoc and writes a sitemap for it.
//
//   node scripts/scaladoc-seo.mjs dist/api https://libsgl.com/api
//
// Each page gets a canonical link to its extensionless URL (Cloudflare Pages
// redirects `Foo.html` to `Foo`), a title that names the package and the site, and a
// description taken from the first paragraph of its documentation.

import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join, relative, sep } from 'node:path';

const [dir, baseArg] = process.argv.slice(2);
if (!dir || !baseArg) {
  console.error('usage: node scripts/scaladoc-seo.mjs <scaladoc dir> <base url>');
  process.exit(2);
}
const base = baseArg.replace(/\/+$/, '');
const SUFFIX = ' | SGL API';
const MAX_DESCRIPTION = 160;
const MIN_DESCRIPTION = 50;
const INDEX_DESCRIPTION =
  'API reference for SGL, the Scala game library: core providers, the GameObject and Screen2D engines, modules, and extensions.';

async function htmlFiles(root) {
  const entries = await readdir(root, { recursive: true, withFileTypes: true });
  return entries
    .filter((e) => e.isFile() && e.name.endsWith('.html'))
    .map((e) => join(e.parentPath ?? e.path, e.name));
}

const escapeHtml = (s) =>
  s.replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

const decodeHtml = (s) =>
  s
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16)))
    .replaceAll('&lt;', '<')
    .replaceAll('&gt;', '>')
    .replaceAll('&quot;', '"')
    .replaceAll('&#39;', "'")
    .replaceAll('&nbsp;', ' ')
    .replaceAll('&amp;', '&');

function summary(html) {
  const cover = html.indexOf('<div class="cover">');
  if (cover < 0) return undefined;
  const doc = html.slice(cover).match(/^<div class="cover">\s*<div class="doc">\s*<p>([\s\S]*?)<\/p>/);
  if (!doc) return undefined;
  const text = decodeHtml(doc[1].replace(/<[^>]+>/g, '')).replace(/\s+/g, ' ').trim();
  if (!text) return undefined;
  if (text.length <= MAX_DESCRIPTION) return text;
  const cut = text.slice(0, MAX_DESCRIPTION - 1);
  return cut.slice(0, cut.lastIndexOf(' ')) + '…';
}

// `sgl/ui/Bar` -> `Bar in sgl.ui`, `sgl/ui/Bar$` -> `Bar object in sgl.ui`, `sgl/ui` -> `sgl.ui package`.
// Scaladoc names a member `Outer$Inner` (of a class) or `Outer$$Inner` (of an object).
function describe(path, isPackage) {
  if (path === 'index') return { title: 'SGL API reference — Scala Game Library', what: 'the SGL API' };
  const parts = path.split('/');
  if (isPackage) {
    const pkg = parts.join('.');
    return { title: `${pkg} package${SUFFIX}`, what: `the ${pkg} package` };
  }
  const pkg = parts.slice(0, -1).join('.');
  const raw = parts.at(-1);
  const isObject = raw.endsWith('$');
  const name = (isObject ? raw.slice(0, -1) : raw).replace(/\$\$?/g, '.') + (isObject ? ' object' : '');
  return { title: pkg ? `${name} in ${pkg}${SUFFIX}` : `${name}${SUFFIX}`, what: pkg ? `${name} in ${pkg}` : name };
}

const files = await htmlFiles(dir);
const dirs = new Set(files.map((f) => relative(dir, f).split(sep).slice(0, -1).join('/')));
const urls = [];

for (const file of files) {
  const rel = relative(dir, file).split(sep).join('/');
  const path = rel.slice(0, -'.html'.length);
  const url = path === 'index' ? `${base}/` : `${base}/${path}`;
  const html = await readFile(file, 'utf8');
  if (html.includes('rel="canonical"')) {
    console.error(`${rel}: already processed`);
    process.exit(1);
  }
  // A package page `sgl/ui.html` sits next to the directory `sgl/ui/`.
  const isPackage = dirs.has(path);
  const { title, what } = describe(path, isPackage);
  const generic = `API reference for ${what} in SGL, the Scala game library for desktop, web, and Android.`;
  const doc = summary(html);
  let description = doc ?? generic;
  if (path === 'index') description = INDEX_DESCRIPTION;
  // A one-line summary such as "Never changes." says too little on its own.
  else if (doc && doc.length < MIN_DESCRIPTION) description = `${/[.!?]$/.test(doc) ? doc : `${doc}.`} ${generic}`;

  const tags = [
    `<title>${escapeHtml(title)}</title>`,
    `<meta name="description" content="${escapeHtml(description)}">`,
    `<link rel="canonical" href="${escapeHtml(url)}">`,
  ].join('\n');
  const replaced = html.replace(/<title>[\s\S]*?<\/title>/, () => tags);
  if (replaced === html) {
    console.error(`${rel}: no <title>`);
    process.exit(1);
  }
  await writeFile(file, replaced);
  urls.push(url);
}

urls.sort();
const sitemap =
  '<?xml version="1.0" encoding="UTF-8"?>\n' +
  '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' +
  urls.map((u) => `<url><loc>${escapeHtml(u)}</loc></url>`).join('\n') +
  '\n</urlset>\n';
await writeFile(join(dir, 'sitemap.xml'), sitemap);
console.log(`Scaladoc SEO: ${files.length} pages updated, ${urls.length} listed in sitemap.xml`);
