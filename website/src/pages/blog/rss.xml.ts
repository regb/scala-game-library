import rss from '@astrojs/rss';
import type { APIContext } from 'astro';

import { blogDescription, blogPosts } from '../../data/blog';

export async function GET(context: APIContext) {
  const posts = await blogPosts(false);
  return rss({
    title: 'SGL Blog',
    description: blogDescription,
    site: context.site!,
    items: posts.map(({ id, data }) => ({
      title: data.title,
      description: data.description,
      pubDate: data.date,
      categories: [data.category],
      link: `/blog/${id}/`,
    })),
  });
}
