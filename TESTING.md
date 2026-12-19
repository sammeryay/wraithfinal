# Test checklist for the new things

This was written without a Paper server to run it on, so test it once before an event
(local Paper 1.21.8, two accounts, `/wraith give`, `/wraith cooldown reset` between tries).

## Infinite Weaving
- [ ] Holding the gem: Weaving is in your effect list and doesn't run out (no particles)
- [ ] `/wraith take <you>` removes it. A real Weaving effect from a potion (it has a timer) is left alone
- [ ] Dying with it: cobwebs spread around where you died
- [ ] The tooltip lists "Infinite Weaving" and the config menu has a switch for it

## Heaven's Dive: the launch
- [ ] Right click on flat ground: you are thrown straight up first, you do NOT fly along the ground
- [ ] The sound is the wind burst (not the firework), and `launch-sound` in config changes it
- [ ] After about 0.6 seconds the dive starts by itself, the way you are looking
- [ ] Right clicking during the rise dives at once
- [ ] After a hit you are thrown up again for the next dive (3 in a row), as before

## Heaven's Dive: hitbox
- [ ] A player 1 to 1.5 blocks off to the side of your path is still hit
- [ ] Halo Rush and normal sword hits did NOT get a bigger hitbox
- [ ] `hitbox-expand: 0` goes back to the normal reach

## Heaven's Dive: height damage
- [ ] Hitting from low down does about the base 3 hearts
- [ ] Hitting from about 20 blocks up does a lot more (3 + 0.25 per block, so 8 hearts)
- [ ] Hitting from very high does 10 hearts and never more (the cap)
- [ ] `damage-cap-hearts: 0` removes the cap
- [ ] Trusted players are not hit at all
