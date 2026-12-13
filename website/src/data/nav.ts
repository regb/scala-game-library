import { studio } from './showcase';
import { repo, skillUrl } from './release.mjs';

export const navLinks = [
  { label: 'Docs', href: '/docs/' },
  { label: 'Showcase', href: '/showcase/' },
  { label: 'Blog', href: '/blog/' },
  { label: 'Community', href: '/community/' },
];

export const footerColumns = [
  {
    title: 'Learn',
    links: [
      { label: 'Introduction', href: '/docs/' },
      { label: 'Why SGL', href: '/docs/why-sgl/' },
      { label: 'Your first game', href: '/docs/getting-started/' },
      { label: 'Tutorials', href: '/docs/tutorials/' },
      { label: 'AI coding agents', href: '/docs/ai-agents/' },
      { label: 'Choosing an engine', href: '/docs/engines/' },
      { label: 'Examples', href: '/docs/examples/' },
    ],
  },
  {
    title: 'Reference',
    links: [
      { label: 'API cheatsheet', href: '/docs/cheatsheet/' },
      { label: 'Bazel rules', href: '/docs/bazel-rules/' },
      { label: 'API reference', href: '/docs/api/' },
      { label: 'Scaladoc', href: '/api/' },
      { label: 'Release notes', href: '/docs/releases/' },
      { label: 'Migration notes', href: '/docs/migration/' },
      { label: 'SGL Agent Skill', href: skillUrl },
      { label: 'llms.txt', href: '/llms.txt' },
    ],
  },
  {
    title: 'Project',
    links: [
      { label: 'Showcase', href: '/showcase/' },
      { label: 'Blog', href: '/blog/' },
      { label: 'Brand & press kit', href: '/brand/' },
      { label: studio.name, href: studio.href },
      { label: 'Community', href: '/community/' },
      { label: 'GitHub', href: repo },
      { label: 'Contribute', href: '/community/#contributing' },
      { label: 'Report an issue', href: `${repo}/issues` },
    ],
  },
];
