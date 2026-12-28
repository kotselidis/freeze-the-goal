# Freeze the Goal

A goal from a real match, frozen in time. Drag a defender to another place, and the GPU plays thousands of possible futures of the attack to show whether the defenders would have won the ball more often.

![A defender is moved by 2.8 metres](media/fix.jpg)

There are 13 goals from seven matches of the Bundesliga and the 2. Bundesliga. The first one is Bayern's 2:1 in Köln on 27 May 2023, the last matchday: minutes before the end, it decided the championship.

This demo is not connected to any club, league or player.

## Start it

You need a Mac with Apple silicon and [JBang](https://www.jbang.dev). Nothing has to be cloned:

```bash
jbang freeze-the-goal@kotselidis/freeze-the-goal
```

JBang fetches JDK 25 if you do not have it, and TornadoVM comes from Maven Central. In a clone of this repository, `./run.sh` builds with Maven instead, with JDK 25.

When it is ready, open http://localhost:8300. Close the page and the server stops too. `KEEP=true` keeps it running, `PORT` changes the port.

## What you can do

- Choose a goal at the top right.
- The attack plays and freezes just before the last pass. Drag any player to another place.
- Compare: how likely was it that the defenders win the ball within 4 seconds, and how likely is it now? And would he have been at the ball of the real attack?
- Click a defender: the brighter a place around him, the more often the defenders win the ball if he stands there.
- **Find the best change** looks for the defender who helps most to win the ball with at most four metres, without more goals in the futures.
- **Play one possible future** shows one of them.
- Click the curve below to freeze another moment. **Space** plays and freezes, **← →** go through time.

## How it works

1. The places of all players and the ball come from the official position data, 25 times a second.
2. Small neural networks learned from real matches how players run, and when the player on the ball keeps it, passes, loses it or shoots. [jitNN](https://github.com/beestream-ai/jitNN) trained them on the GPU. For each goal, others play: those who learned from the six other matches and have never seen this one.
3. [TornadoVM](https://www.tornadovm.org) plays the futures on the GPU, written in Java: each thread plays one, up to 9 seconds, five steps a second.
4. Situations are compared with the same luck, so that a difference comes from the change and not from chance.
5. [Quarkus](https://quarkus.io) serves the page.

The tests compare the GPU with the same futures in plain Java.

## How good are the chances?

The players learned from six matches and were tested on the seventh, for each of the seven, at moments with the ball in the other half. The order says how well the dangerous moments, or those before the ball is won, are told from the others: 0.5 is guessing, 1 is perfect.

| | Defenders win the ball within 4 s | Ball in the box or a shot within 4 s | Shot within 9 s |
|---|---|---|---|
| Moments | 3,407 | 3,266 | 3,529 |
| The futures say | 39 % | 9 % | 11 % |
| In reality | 43 % | 13 % | 11 % |
| Order: the futures | 0.68 | 0.87 | 0.81 |
| Order: a simple rule that only knows where the ball is | 0.62 | 0.84 | 0.77 |
| Order: the futures with the defenders of another moment | **0.54** | 0.88 | 0.81 |

- "Win the ball" also counts when it goes out.
- For winning the ball soon, it clearly matters where the defenders stand. For the box, a shot or a goal, no difference could be shown. That is why the page compares only the first when you move a player.
- This does not show that it would really have happened. The players learned what usually goes together in matches. Take it as an idea to discuss, not as a judgement of a player.

## What it cannot do

- It cannot judge places where nobody ever stands. If you send defenders to the far corner, the answer makes no sense.
- There are no high balls in the futures, no rebounds and no fouls. How well the goalkeeper stands does not change how likely a shot is a goal.

## Train the players again

The trained players and the goals are part of the demo. To train them yourself, download the matches (about 400 MB each) from the source below. Put the match information, the events and the positions of each match in a folder of its own, as `match.xml`, `events.xml` and `positions.xml`:

```bash
./train.sh folder
```

This also cuts out the goals: all from open play, except those less than two seconds after the ball was won. With seven matches it took one minute on an M4 Pro.

`./train.sh folder check` repeats the test above. With seven matches that took about five minutes on an M4 Pro.

## Data

M. Bassek, R. Rein, H. Weber, D. Memmert, [An integrated dataset of spatiotemporal and event data in elite soccer](https://doi.org/10.1038/s41597-025-04505-y), Scientific Data 12, 195 (2025). [Data](https://doi.org/10.6084/m9.figshare.28196177) of the Deutsche Fußball Liga, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The attacks before the goals were cut out, rounded to centimetres and turned so that the attack goes to the right.
