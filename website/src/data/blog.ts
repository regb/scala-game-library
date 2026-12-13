import { getCollection, type CollectionEntry } from 'astro:content';

export const storyDate = (data: CollectionEntry<'blog'>['data']) => data.draftedOn ?? data.date;

/** All posts, newest story first. */
export async function blogPosts(includeDrafts = import.meta.env.DEV) {
  const posts = await getCollection('blog', ({ data }) => includeDrafts || !data.draft);
  return posts.sort((a, b) => storyDate(b.data).getTime() - storyDate(a.data).getTime());
}

export const formatDate = (date: Date) =>
  date.toLocaleDateString('en-US', { year: 'numeric', month: 'long', day: 'numeric', timeZone: 'UTC' });

export const blogDescription =
  'Stories from making Rat Trap, WinSmash and Fish Escape, and early tutorials on cross-platform game development in Scala.';

export const feedLink = {
  tag: 'link' as const,
  attrs: { rel: 'alternate', type: 'application/rss+xml', title: 'SGL Blog', href: '/blog/rss.xml' },
};
