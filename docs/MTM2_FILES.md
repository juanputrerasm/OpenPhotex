# MTM2 game data files

Small text files Monster Truck Madness 2 reads besides its levels and trucks. Each reader
follows how MONSTER.EXE 2.00.42 reads the file (routine addresses in brackets); the stock files
are checked in `test/stock.test.ts`.

## `.KLP`: loop points (`parseKlp`, 0x524730)

Beside a `.WAV` in `SOUND\` (SOUND.POD, MUSIC.POD): when the game loads a sample, it looks for
the `.KLP` of the same stem. Whitespace-separated integers:

| Type | Then | Meaning |
|---|---|---|
| 0 | | no loop |
| 1, 2 | `start end` | one loop; the game keeps `end - 1` |
| 3 to 6 | `count`, then `count` lines `end start` | 1 to 20 loops (note the order) |

An end of 0 or less means "to the end of the sample". The game drops the loop points when a
start is negative or past the sample's length, an end is past it, or a single loop is shorter
than 200. Types 1, 3 and 4 set playback mode 1, types 2, 5 and 6 mode 2, and types 4 and 6 a
flag; what the modes and the flag do is not traced yet. `parseKlp` returns `null` where the game
would ignore the file, and leaves the length checks to the caller, who has the WAV.

Stock: 32 files. 26 are type 1 (most `1 0 0`, a whole-sample loop; engine idles start partway,
`IDLE2M1.KLP` at 86339); six are type 3 with 4 to 9 loops (engine acceleration, helicopter,
jungle, rain, train).


`writeKlp` is the inverse: the same tokens, space-separated, ending CRLF. An open loop end is written 0, so a one-loop type 1 over the whole sample is `1 0 0`.
## `SOUNDnnn.TXT`: a level's ambient sounds (`parseMtmAmbientSounds`, 0x42a1a0)

`DATA\SOUNDnnn.TXT` in SOUND.POD, where `nnn` is the SIT's ambient sound number (the first value
of `!ambient sound,track length,weather mask`). Positional, a label line before each value:

```
checkpoint wav file          airhorn.wav
finish lap wav file          check2.wav
number of one-shots          n, then the column labels and n lines
    wavName, vol, timerMin, timerMax, weatherMask
number of looping sounds     m, then the column labels and m lines
    wavName, vol, weatherMask
```

One-shots play at random intervals between `timerMin` and `timerMax` seconds. A weather mask
has one bit per weather state, bit 0 Clear to bit 8 Pitch Black (`weatherMaskIncludes`): 511 is
every weather, 64 Dusk only, 384 Night and Pitch Black.

## `SUN.TXT`: sun and lens flare (`parseMtmSun`, 0x578a50)

`DATA\SUN.TXT` in STARTUP.POD, loaded only in Clear and Cloudy weather. Positional, each value
after a `//` comment line: type (0 point, 1 offset), the initial position `x,y,z` in 1/256 ft,
the master radius (a radius that fills the screen), the layer count and layers
(`texture, axis position, radius, texX1, texY1, texX2, texY2`, no comments between them), then
the ray count and rays (`x, y, z` in 1/256 ft, the points tested for the sun's visibility).
A layer's axis position places it on the line from the sun through the screen centre.

## `.LOC`: TRI Message System (`parseLoc`, 0x522f50)

`UI\MTM2-FUN.LOC` (93 joke wordings) and `UI\MTM2-PIG.LOC` (142, Pig Latin) in UI.POD. The
first three lines must be `TRI Message System`, `256`, `LOC`. Then `@@TAG` (the message as the
game writes it), `@@STRING` (the replacement) and `@@COMMENT` (ignored) blocks of one or more
lines, joined with `\n`, until `@@END`. A pair is kept when the next `@@TAG` or the end arrives.

## `POWERBIG.200`, `.400`, `.480`: cockpit layout (`parseCockpitLayout`)

`DATA\POWERBIG.<screen height>` in COCKPIT.POD. Each value or group follows a `;` comment
naming it; the three stock files share the same 28 comments. `parseCockpitSections` keeps them
as written, and `parseCockpitLayout` reads them in order: background images, the 3D window,
speedometer and tachometer (centre, radius, needle model, zero angle, degrees per mph or rpm,
face redraw rectangle), steering wheel and erase rectangles, the steering wheel base name, the
mirrors (location, angles, translation, zoom, bitmap rectangle and name), the shifter and the
shift light. The game's reader is not traced yet; the mirror's angles (0, 0, 32768) and zoom
(49152) suggest 1/65536 turns and 16.16 fixed point.

## `.rpl`: instant replays and demos (`parseMtmReplay`, `writeMtmReplay`, 0x565050, 0x5659f0)

The engine's record of a race, as CRLF text (`core/Demo.c`): `demoLevel`, the track, `weather`,
`vehicleCount` and a truck file and driver name per vehicle, `detailLevel`, `demoRecordPtr` and
`demoRecordCount`, `Original object locations` with each SIT box's x, y, z, theta, phi, psi, then
records every 0x4000 ticks (0.25 s; time is in 1/65536 s). A `type,time` line starts a record, then
label and value pairs: type 0 a vehicle (position, body velocity, angles, rates, number, steering,
four tire angles, throttle and brakes and course segment, damage code and gear), type 1 an object
(the same up to the number). The game's ring holds 2240 records. See JSTrackViewer's
`docs/MTM2_REPLAY_FORMAT.md` for measurements made from replays.

After the counted records come three blocks of OpenMTM2's that the games never read: `OpenMTM2 samples` (version
1, a count, then `time,number,x,y,z,theta,phi,psi,fsteering,rsteering,` four tire angles, `throttle,speed`: the
trucks between records, 16 Hz) and `OpenMTM2 crush` (version 1, a count, then `time,car,share`: a top-crush car's
crushed share, 0 to 1, from that time on, which no record holds) and `OpenMTM2 parts` (version 1, a count, then `time,number,off,hanging`: which
of vehicle `number`'s destructible parts, bit n its `.TR2`'s part n, are off and which hang from their hinges from
that time on). There is no separate demo format: the game's
debug "Load demo" and "Save demo" read and write these files, and `DEMO\DEMO1.DMO` in `STARTUP.POD` is empty.

## `.mtm`: saved games (`parseMtm2SavedGame`, `writeMtm2SavedGame`, 0x41a557, 0x41ae80)

A race in progress ("Saved Game Files (*.mtm)", `CRace::saveGame` and `CRace::loadGame` in RACE.CPP), CRLF text, one
value per line: `MonsterTruckMadness 2.00` (any other first line is refused with "Invalid saved game version
string"), the player's truck (a truck catalogue name, the TRK's file name, matched ignoring case), the race's index in
the game's track catalogue (`CRace + 0xa548`), its laps (`+0xa54c`), the number of trucks (`+0xa0f8`) and per truck its
catalogue name, tire cut, suspension and transfer (the Garage setup, `+0x5c`, `+0x60`, `+0x64` of its 0x88-byte race
entry), then the weather. The rest of the file is a whole SIT as the debug "Save situation" writer (0x553230) prints
it, which the SIT loader (0x551f90) reads back when the race resumes: the level's header with the race clock
(`$racetime, raceStartTime, dragDebugTimer`), the live trucks under `*** Vehicles ***`, then the objects, course,
stadium and backdrop.

Each live truck record (0x4c0360) is a level's grid record with its values filled in, and one more line pair: `ipos`,
`bvel`, `theta,phi,psi`, `p,q,r` and the axles as `%f`; `xm.gear` (`+0x58c`); `ap.autopilot,ap.cnumber`;
`ap.speed_control,ap.course_control,ap.lasterror`; `!ap.courseToFollow`; `@damageCode` (`+0x1764`, `%u`), which a
level's own SIT does not have; the helicopter; `^segments,laps,staged,bonusLaps,finishedRace,nextcheckpoint`
(`+0x8f0`, `+0x8f4`, `+0x8fc`, `+0x900`, `+0x904`, `+0xfa8`); `totalracetime,fastestLap,dragTimer` (`+0xfa4`,
`+0xfa0`, `+0x90c`); then 20 laps, each a `***Lap time***` (`+0xf50`) and 20 `*****Checkpoint times*****`
(`+0x910`). `parseMtmSit` reads them into each truck's `state`, and the race clock line into `raceTimes`; `replaceSitVehicles` puts live trucks and the race
clock into a level's own SIT text, and `writeMtm2Sit` writes a truck's `state` when it has one.

## `player.pro`: the drivers (`parseMtmPlayerPro`, `writeMtmPlayerPro`, 0x4ca1d0, 0x4dae90, 0x4da480)

Text in the game folder, one value a line, CR LF: the version (103), the number of drivers, the selected driver
(1-based), then each driver. Version 103's driver: the name, an integer, an integer kept as a byte, seven text
lines, a count of text and integer pairs and the pairs, three integers, a truck, a track and four integers
(default 1, 1, 600, 1; read as the Garage's tire cut, suspension and transfer, then one more). Versions 100 to 102
lack the parts from the second line, from the first two lines, or from the pairs on (see the module's comment).

## `MTM2 High Scores`: the Hall of Fame (`parseMtmHighScores`, `writeMtmHighScores`)

The file has no extension. Its text is enciphered in 8-byte blocks by a TEA-like cipher with a fixed key, 64
rounds and a sum that depends on the block's place (the module's comment has the algorithm; a file ends with one
block past the text). Plain, it lists the number of tracks; per track its name and its number of entries; per
entry the date, the driver, the truck's name, the time in seconds, the points, the skill level and `1` for a
Summit Rumble or `0` for a race, each on its own line. `highscor.mtr`, which the exe can also read and write,
is dead code in 2.00.42.

## `.TRN`: Monster Truck Madness tournaments (`parseTrn`, `writeTrn`)

`TOURNEY\*.TRN` in `STARTUP.POD` of MTM1 and MTM2 (`TRI.TRN`, `DOUG.TRN`, `WHIRL.TRN`), each with a
plain-text description beside it. Only MTM1 reads them (its custom tournament editor writes them,
`MONSTER.EXE` 1.00 at 0x4c6960); MTM2 ships the files and no code for them.

Text, a label line then its value, CRLF line ends; two of the stock files end with a Ctrl+Z,
which closes the text:

    == Tournament Name ==
    == Tournament Description File ==
    == Has Drag Race Flag ==          1 when an event is a drag race (the game then wants 2, 4 or 8 trucks)
    == Number Of Tracks ==
    == Track Entry #n ==              file,laps (laps 0 for a drag strip or a rally)

The game takes at most 16 events (`TRN_MAX_EVENTS`) and 1 to 20 laps (`TRN_MAX_LAPS`).
`parseTrn` finds the values by their labels, returns null without a name label, and warns when the
count disagrees with the entries. `writeTrn` writes the game's form, without the Ctrl+Z.

## SIT header lines of the setup screens (`parseMtmSit`)

`logoBmp` ("Track Logo .BMP file"), `mapBmp` ("Track Map .BMP file", MTM1's zoom map),
`descriptionTxt` and `announcerWav`, as written, null where the line is missing. `dragParTime` is
the fly-by line of a type 1 track read as a number: MTM1 draws the computer's drag times within
half a second of it (0x4bbd60). Track type 0 is free roam (`sitTrackTypeName` "FREE ROAM").
