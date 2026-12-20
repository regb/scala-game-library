# SGL Website

Astro + Starlight documentation site for the Scala Game Library.

## Development

```bash
cd website
pnpm install
pnpm dev
```

## Build

```bash
pnpm build
pnpm preview
```

To generate Scaladoc locally (published at `/api/` by CI):

```bash
bazel build //website:scaladoc
cp -rL bazel-bin/website/scaladoc website/dist/api
chmod -R u+w website/dist/api
(cd website && node scripts/scaladoc-seo.mjs dist/api https://libsgl.com/api)
```

The last step gives each Scaladoc page a canonical URL, a title, and a description, and
writes `dist/api/sitemap.xml`, which `public/robots.txt` lists next to the Astro sitemap.

The site is static. `.github/workflows/website.yml` deploys it to the `libsgl`
Cloudflare Pages project: `master` goes to https://libsgl.com, and pull requests
from this repository get a preview URL.

## Structure

- `src/content/docs/index.mdx` — landing page (Starlight splash template)
- `src/components/Hero.astro` — overrides Starlight's hero on the landing page
- `src/components/Landing.astro` — landing page sections
- `src/content/docs/showcase.mdx`, `community.mdx` — top-level splash pages
- `src/content/docs/docs` — documentation pages; the sidebar is defined in `astro.config.mjs`
- `src/components/Header.astro`, `Footer.astro`, `MobileMenuFooter.astro` — Starlight overrides
  adding the site navigation (links in `src/data/nav.ts`) and the site footer
- `src/data/showcase.ts` — games and examples shown on the landing and showcase pages
- `src/assets/showcase` — their screenshots, captured from the HTML5 builds and optimized at build time
- `src/styles/custom.css` — theme tokens (light and dark) and landing page styles
- `public/logo.svg`, `public/favicon.svg` — branding assets

Code samples in the docs should compile against the current API. Load assets in `create()` or a
`lazy val`, never in a plain `val`, because the generated assets provider is mixed in after the
game trait.

## Publishing a release

The version in `website/package.json` identifies the private site package. The SGL version and matching starter links
come from `src/data/release.mjs`. Until the first release, the site uses the archive in `src/data/starter.json` and displays a prerelease label.

1. Publish the SGL release on GitHub with a tag such as `v0.1.0`.
2. In `regb/sgl-starter-project`, pin that tag’s full SGL commit in `MODULE.bazel`.
   Build and test the starter, then tag the starter with the same name.
3. Update `src/data/starter.json` to the tagged commits and run `tools/check-starter` from the repository root on Linux with Mesa.
   Set `releaseTag` in `src/data/release.mjs` and record highlights and migration steps in
   `src/content/docs/docs/releases.mdx`. Keep older releases below the latest entry.
4. With tags fetched locally, run `pnpm build` and `node scripts/check-release.mjs`.
   The website workflow also checks the generated agent links and the tagged starter’s pin.
5. Give a fresh agent the prompt from the homepage. Verify it builds the starter, tests a
   gameplay change, inspects the captured frames, and runs the game in a browser.

Edit the agent guide in `src/data/start.md.txt`. The build renders it at `/start.md`
with the same version, starter archive, and skill revision used by the site.
