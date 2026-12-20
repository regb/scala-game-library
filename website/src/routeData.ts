import { defineRouteMiddleware } from '@astrojs/starlight/route-data';

// Search engine metadata added to every Starlight page: a fuller <title>, and
// schema.org data describing the site, the library, and where each docs page sits.

const SITE = 'https://libsgl.com';
const REPO = 'https://github.com/regb/scala-game-library';
const HOME_TITLE = 'SGL — Scala game engine for desktop, web, and Android';
const BRAND_SUFFIX = ' | SGL';
const LONG_BRAND_SUFFIX = ' | SGL Scala Game Library';
// Search results cut titles at about 60 characters.
const MAX_TITLE_LENGTH = 60;

type HeadEntry = { tag: string; attrs?: Record<string, string | boolean | undefined>; content?: string };

function jsonLd(data: object): HeadEntry {
  return {
    tag: 'script',
    attrs: { type: 'application/ld+json' },
    content: JSON.stringify(data).replaceAll('<', '\\u003c'),
  };
}

function pageTitle(id: string, title: string): string {
  if (id === '') return HOME_TITLE;
  if (!title.endsWith(BRAND_SUFFIX)) return title;
  const longer = title.slice(0, -BRAND_SUFFIX.length) + LONG_BRAND_SUFFIX;
  return longer.length <= MAX_TITLE_LENGTH ? longer : title;
}

function homeSchema(description: string): object {
  return {
    '@context': 'https://schema.org',
    '@graph': [
      {
        '@type': 'WebSite',
        '@id': `${SITE}/#website`,
        name: 'SGL',
        alternateName: ['Scala Game Library', 'SGL — Scala Game Library'],
        url: `${SITE}/`,
        inLanguage: 'en',
      },
      {
        '@type': 'SoftwareSourceCode',
        '@id': `${SITE}/#software`,
        name: 'SGL (Scala Game Library)',
        description,
        url: `${SITE}/`,
        codeRepository: REPO,
        programmingLanguage: 'Scala',
        runtimePlatform: ['JVM', 'Scala.js', 'Scala Native', 'Android'],
        license: 'https://opensource.org/licenses/MIT',
        author: { '@type': 'Person', name: 'Regis Blanc' },
      },
    ],
  };
}

function breadcrumbSchema(id: string, title: string): object | undefined {
  // id is the page path without slashes at either end, such as `docs/tutorials/coin-dash`.
  if (!id.startsWith('docs/')) return undefined;
  const crumbs = [{ name: 'Docs', url: `${SITE}/docs/` }];
  if (id.startsWith('docs/tutorials/')) crumbs.push({ name: 'Tutorials', url: `${SITE}/docs/tutorials/` });
  crumbs.push({ name: title, url: `${SITE}/${id}/` });
  return {
    '@context': 'https://schema.org',
    '@type': 'BreadcrumbList',
    itemListElement: crumbs.map((crumb, i) => ({
      '@type': 'ListItem',
      position: i + 1,
      name: crumb.name,
      item: crumb.url,
    })),
  };
}

export const onRequest = defineRouteMiddleware((context) => {
  const route = context.locals.starlightRoute;
  const id = route.id.replace(/^\/+|\/+$/g, '');
  const head = route.head as HeadEntry[];

  const title = head.find((entry) => entry.tag === 'title');
  if (title?.content) title.content = pageTitle(id, title.content);

  if (id === '') {
    head.push(jsonLd(homeSchema(route.entry.data.description ?? '')));
  } else {
    const breadcrumbs = breadcrumbSchema(id, route.entry.data.title);
    if (breadcrumbs) head.push(jsonLd(breadcrumbs));
  }
});
