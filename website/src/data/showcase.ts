import type { ImageMetadata } from 'astro';

import hearthwheel from '../assets/showcase/hearthwheel.jpg';
import ratTrap from '../assets/showcase/rat-trap.png';
import sunkenObservatory from '../assets/showcase/sunken-observatory.png';
import winsmash from '../assets/showcase/winsmash.png';

export const repo = 'https://github.com/regb/scala-game-library';

export const studio = {
  name: 'Smart Dino Games',
  href: 'https://smartdinogames.com/',
};

export interface ShowcaseEntry {
  title: string;
  onHomepage?: boolean;
  tag: string;
  body: string;
  image: ImageMetadata;
  imageAlt: string;
  href: string;
  /** Direct external action button shown at the bottom of the card. */
  cta: { label: string; href: string };
  platforms: string[];
}

export const spotlight: ShowcaseEntry = {
  title: 'Rat Trap',
  tag: 'Puzzle · Smart Dino Games',
  body: 'Block the rat’s path to the cheese in over 100 hex-grid puzzles.',
  image: ratTrap,
  imageAlt: 'Rat Trap: a grey rat next to a mousetrap with cheese, beside the game logo',
  href: 'https://smartdinogames.com/games/rat-trap/',
  cta: { label: 'Play web trial ↗', href: 'https://smartdinogames.com/games/rat-trap/play/' },
  platforms: ['Android', 'Web trial'],
};

export const moreGames: ShowcaseEntry[] = [
  {
    onHomepage: true,
    title: 'Sunken Observatory',
    tag: 'Roguelike · Open source',
    body: 'Dive through eight flooded floors, recover the Lodestar, and escape the rising water.',
    image: sunkenObservatory,
    imageAlt: 'Sunken Observatory: the game title under a golden star, with a knight and three monsters in pixel art between flooded stone towers',
    href: 'https://github.com/regb/sunken-observatory',
    cta: { label: 'Play game ↗', href: 'https://regb.github.io/sunken-observatory/' },
    platforms: ['Web', 'Desktop', 'Native'],
  },
  {
    onHomepage: true,
    title: 'Hearthwheel',
    tag: 'Factory & Defense · Open source',
    body: 'Build a clockwork factory and defend its hearth as the seasons change.',
    image: hearthwheel,
    imageAlt: 'Hearthwheel: four seasonal slices of a top-down factory with conveyor belts, machines, and a glowing hearth across Spring, Summer, Autumn, and Winter',
    href: 'https://github.com/regb/hearthwheel',
    cta: { label: 'Play game ↗', href: 'https://regb.github.io/hearthwheel/' },
    platforms: ['Web', 'Desktop', 'Native'],
  },
  {
    title: 'WinSmash',
    tag: 'Arcade · Smart Dino Games',
    body: 'Close waves of pop-ups before your computer crashes.',
    image: winsmash,
    imageAlt: 'WinSmash: a cartoon hammer smashes an error dialog window next to the game title, over a green field',
    href: 'https://smartdinogames.com/games/winsmash/',
    cta: { label: 'View game ↗', href: 'https://smartdinogames.com/games/winsmash/' },
    platforms: ['Android'],
  },
];

export const homepageGames = [spotlight, ...moreGames.filter((game) => game.onHomepage)];
