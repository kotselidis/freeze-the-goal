# What If

A goal from a real match, frozen in time. Drag a defender to another place, and the GPU plays a million possible futures of the attack to show whether that would have helped.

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
- **Play one possible future** shows one of the million.
- Click the curve below to freeze another moment. **Space** plays and freezes, **← →** go through time.

## How it works

1. The places of all 22 players and the ball come from the official position data, 25 times a second.
2. [TornadoVM](https://www.tornadovm.org) runs the futures on the GPU, written in Java: each of 1,048,576 threads plays one, up to 9 seconds. The player on the ball passes, runs or shoots; the others run free, mark, press and cut out passes.
3. Situations are compared with the same luck, so that a difference comes from the change and not from chance.
4. [Quarkus](https://quarkus.io) serves the page.

The tests compare the GPU with the same futures in plain Java.

## What it cannot do

- The players in the futures are simple. How likely a shot is a goal is fitted to 130 shots in seven matches. How the players decide is fitted to the first half of another match, and to how often passes in six matches lead to a shot.
- Use it to compare and discuss, not as a judgement of a player.

## How good are the chances?

They were compared with a whole match, VfL Bochum against Bayer 04 Leverkusen, at 520 moments with the ball in the other half:

| | A shot within 9 seconds |
|---|---|
| The futures say | 12 % |
| In reality, without losing the ball | 9 % |
| In reality, also after winning it back | 13 % |

- On average that fits. But when the futures see much danger, they see too much: where they say 58 %, it was 35 %.
- They were not proven better at telling dangerous moments from harmless ones than a simple rule that only knows where the ball is. In the second half, which was not used for fitting, only 4 attacks ended in a shot without losing the ball. That is too few to decide it.
- "Find the best change" depends on how the players decide: other plausible numbers suggested another defender at the same moment. Take it as an idea to discuss.
- Leverkusen had only ten players after seven minutes, so this match is not a typical one.

- There are no high balls in the futures, no rebounds and no fouls, and it does not know what a player could see.

## Data

M. Bassek, R. Rein, H. Weber, D. Memmert, [An integrated dataset of spatiotemporal and event data in elite soccer](https://doi.org/10.1038/s41597-025-04505-y), Scientific Data 12, 195 (2025). [Data](https://doi.org/10.6084/m9.figshare.28196177) of the Deutsche Fußball Liga, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). 13.6 seconds were cut out, rounded to centimetres and turned so that the attack goes to the right.
