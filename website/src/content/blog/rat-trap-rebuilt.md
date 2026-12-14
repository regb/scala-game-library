---
title: Rat Trap, Rebuilt
description: Rat Trap was the first Android game I finished, and the game SGL came out of. I’ve now rebuilt it with SGL. You can try the game in your browser.
date: 2026-12-14
author: Régis Blanc
category: Games
cover:
  src: /resources/rat-trap/modern/feature-graphics-android.webp
  alt: Rat Trap by Smart Dino Games.
  width: 1024
  height: 500
---

In 2019, I wrote about how we had spent three years turning my puzzle game about a rat into *Fish Escape*, a puzzle game about a penguin. I ended the article on a rather optimistic note.

*Although next time, we hope it's going to take less than three years...*

Three years later, I started working on the rat again.

[Rat Trap](https://smartdinogames.com/games/rat-trap/) was the first Android game I ever finished. I wrote the code, drew the rat, published the game on Google Play and, to my great satisfaction, a number of people whom I had never met played it and seemed to enjoy it.

Here is a screenshot of Rat Trap 0.1 that I shared in 2015.

![The original Rat Trap, with a brown rat and four traps on a green hexagonal board.](/resources/rat-trap/screenshots/rat-trap-v0.1.png)

I am still quite fond of that rat.

## A small change to the cheese

In that version, you put a trap on an empty tile. The rat takes one step towards the nearest edge of the board. You put down another trap, and so on until the rat can no longer get out or has helped itself to the cheese.

At some point I thought it would be nice to put the cheese *on* the board. This was a fairly small change to the program. I already had an algorithm to find the shortest path to any of the tiles along the edge. I just had to give it a different set of destinations.

It did give me a rather interesting problem, though. Suppose I put a piece of cheese two moves away from the rat. How on earth are you going to surround it in two moves?

Well, what if I also give you a lure? Put it closer to the rat than the cheese and the rat will go after it. If the two are equally far away, the rat has the good taste to prefer the cheese.

This is the part of making a puzzle game that I particularly enjoy. You spend quite some time making the rat sufficiently clever to find the shortest path to the cheese. Then you spend considerably more time figuring out how to take advantage of the fact that it will do exactly that.

## Where would you put the first can?

Eleven years later, the rat has taken up residence in a slipper.

![Level 4-14 in Rat Trap 1.3.2. The rat peeks out of a tartan slipper at the top right of the kitchen floor, just above a hole. Three pieces of cheese are spread across the board.](/resources/rat-trap/2026/rat-trap-132-before.webp)

This is level 4-14 of the rebuilt game. The cans have taken over the job of the traps. All four holes are connected. You also have one cover to close a hole and one lure.

Suppose I put a can in the middle of the top row. The rat ducks into the hole.

![After the first move, a can sits in the middle of the top row. The slipper is empty and the rat is peeking out of the tunnel entrance just below it.](/resources/rat-trap/2026/rat-trap-132-after.webp)

Now, when I wrote the code for the tunnels, I was quite pleased with how little work was involved. I already had a graph. I just had to add a few edges.

I had conveniently overlooked the fact that the person playing the game couldn't see my graph.

Suppose you want to use your cover now. There are three other holes. Which one are you going to cover?

This is why, in the tutorial, you can follow the little paw prints right up to the hole and see where the rat will come out.

There are now 112 levels in seven chapters. If you get tired of trying to outsmart the rat, at some point I give you a hammer. And if you get tired of protecting the cheese, I give you a spatula to scoop it off the board.

There's also a Daily Challenge. Each day, everybody in the same tier gets the same puzzle. Your first attempt counts towards the leaderboard. You can play it again for practice, which is particularly convenient if you figure out what your first move should have been immediately after making it.

![The December 12 Daily Challenge. Four slippers, two cans and three holes stand between the rat and a single piece of cheese.](/resources/rat-trap/2026/rat-trap-132-daily.webp)

## Could you take that screenshot again?

I wrote the original Rat Trap in Scala, directly against the Android API. When I started working on my next game, I pulled the code I wanted to reuse out of Rat Trap. That was the beginning of [SGL](/), the Scala Game Library.

This time, I got to use the library to write the game I had extracted it from.

One very practical consequence is that I can now run Rat Trap on my desktop. Suppose I want a screenshot of level 4-14 for Google Play. I start the game, get to the right level, make a few moves and take the picture. I do this for several levels. Then I do it all over again on a tablet.

Then I decide I don't like the way I drew one of the buttons.

With the help of a coding agent, I wrote a script that runs the desktop game at the different screen sizes, plays through the moves and takes the pictures. I can now regenerate the whole set with one command.

I do still have to look at the pictures. If I move a button, the script will very diligently click where the button used to be.

So what would it take for the agent to check its own work? I could ask the game which level it's running. But if I managed to draw the wrong level number on the screen, the game would quite happily tell me everything was fine.

For that particular bug, you have a considerable advantage over my script. You can read the top left corner of the screenshot.

## Your turn

You can [try the game in your browser](https://smartdinogames.com/games/rat-trap/play/) or [get the full game for free on Google Play](https://play.google.com/store/apps/details?id=com.smartdinogames.rattrap).

If you make it to level 4-14, I'd be curious to know where you put that first can.
