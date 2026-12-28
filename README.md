# What If

A goal from a real match, frozen in time. Drag a defender to another place, and the GPU plays thousands of possible futures of the attack to show whether that might have helped.

![A defender is moved by four metres](media/fix.jpg)

The match is 1. FC Köln against FC Bayern München on 27 May 2023, the last matchday. Bayern's 2:1, minutes before the end, decided the championship.

This demo is not connected to any club, league or player.

## Start it

You need a Mac with Apple silicon and JDK 25:

```bash
./run.sh
```

When it is ready, open http://localhost:8300. Close the page and the server stops too. `KEEP=true` keeps it running, `PORT` changes the port.

## What you can do

- The attack plays and freezes just before the last pass. Drag any player to another place.
- Compare: how likely was a goal from this moment, and how likely is it now? And would he have been at the ball of the real attack?
- Click a defender: the brighter a place around him, the fewer goals if he stands there.
- **Find the best change** looks for the defender who helps most with at most four metres.
- **Play one possible future** shows one of them.
- Click the curve below to freeze another moment. **Space** plays and freezes, **← →** go through time.

## How it works

1. The places of all 22 players and the ball come from the official position data, 25 times a second.
2. Small neural networks learned from six other matches how players run, and when the player on the ball keeps it, passes, loses it or shoots. [jitNN](https://github.com/beestream-ai/jitNN) trained them on the GPU. They have never seen this match.
3. [TornadoVM](https://www.tornadovm.org) plays the futures on the GPU, written in Java: each thread plays one, up to 9 seconds, five steps a second.
4. Situations are compared with the same luck, so that a difference comes from the change and not from chance.
5. [Quarkus](https://quarkus.io) serves the page.

The tests compare the GPU with the same futures in plain Java.

## How good are the chances?

The players learned from six matches and were tested on the seventh, for each of the seven: 3,529 moments with the ball in the other half.

| A shot within 9 seconds, without losing the ball | |
|---|---|
| The futures say | 11 % |
| In reality | 11 % |

| Telling dangerous moments from harmless ones (0.5 is guessing, 1 is perfect) | |
|---|---|
| The futures | 0.81 |
| A simple rule that only knows where the ball is | 0.77 |
| The futures, but with the defenders of another moment | 0.81 |

- They are better than the simple rule, by more than chance. Where they see most danger, they see too much: they say 59 %, and it was 43 %.
- The defenders clearly matter for what happens next. When a player really loses the ball, the players here give that a chance of 11.6 %; with the defenders of another moment 7.8 %; usually it is 4.9 %.
- For a shot within 9 seconds, no difference could be shown. So a small change in the chances is an idea to discuss, not advice for a coach and not a judgement of a player.

## What it cannot do

- It cannot judge places where nobody ever stands. If you send defenders to the far corner, the answer makes no sense.
- There are no high balls in the futures, no rebounds and no fouls. How well the goalkeeper stands does not change how likely a shot is a goal.

## Train the players again

The trained players are part of the demo. To train them yourself, download the matches (about 400 MB each) from the source below. Put the match information, the events and the positions of each match in a folder of its own, as `match.xml`, `events.xml` and `positions.xml`:

```bash
./train.sh folder
```

`./train.sh folder check` repeats the test above. With seven matches that took about five minutes on an M4 Pro.

## Data

M. Bassek, R. Rein, H. Weber, D. Memmert, [An integrated dataset of spatiotemporal and event data in elite soccer](https://doi.org/10.1038/s41597-025-04505-y), Scientific Data 12, 195 (2025). [Data](https://doi.org/10.6084/m9.figshare.28196177) of the Deutsche Fußball Liga, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). 13.6 seconds were cut out, rounded to centimetres and turned so that the attack goes to the right.
