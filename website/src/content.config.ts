import { defineCollection } from 'astro:content';
import { glob } from 'astro/loaders';
import { z } from 'astro/zod';
import { docsLoader } from '@astrojs/starlight/loaders';
import { docsSchema } from '@astrojs/starlight/schema';

export const collections = {
  docs: defineCollection({ loader: docsLoader(), schema: docsSchema() }),
  // Separate from the docs, so posts stay out of llms.txt.
  blog: defineCollection({
    loader: glob({ base: './src/content/blog', pattern: '**/*.{md,mdx}' }),
    schema: z.object({
      title: z.string(),
      description: z.string(),
      date: z.coerce.date(),
      author: z.string().min(1),
      cover: z.object({
        src: z.string().startsWith('/'),
        alt: z.string().min(1),
        width: z.number().int().positive(),
        height: z.number().int().positive(),
        pixelated: z.boolean().default(false),
      }).optional(),
      category: z.enum(['Releases', 'Engineering', 'Games']),
      /** Keep historical pieces distinct from current guidance. */
      archived: z.boolean().default(false),
      /** Use the original draft for archive order without backdating publication. */
      draftedOn: z.coerce.date().optional(),
      draft: z.boolean().default(false),
      archiveNote: z.string().optional(),
      archiveLinks: z.array(z.object({ label: z.string(), href: z.string() })).default([]),
    }),
  }),
};
