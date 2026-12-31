<img width="1600" height="1200" alt="2-done" src="https://github.com/user-attachments/assets/fc49dd1f-2dac-4950-aebb-5ecd30155ba5" />


# Aftershock

Aftershock takes your own copy of **Disaster Report** for the PlayStation 2 and gives you the game's program as C source code: Irem's earthquake survival game, the North American version (SLUS-20561), decompiled function by function.

It is meant as a record of the game and as a starting point. With the source and the files from your own disc, anyone can study how the game works or bring it to another machine.

The app does not contain the game's files and does not download them. You need your own copy.

## Get the app

Download the one for your computer from [Releases](../../releases) and unpack it. Nothing else has to be installed.

| Computer | File |
|---|---|
| Windows 10 or 11, 64-bit | `Aftershock-windows.zip` |
| Mac with an Intel processor, macOS 10.14 or newer | `Aftershock-mac-intel.zip` |
| Mac with Apple silicon, macOS 11 or newer | `Aftershock-mac-apple-silicon.zip` |

The apps are not signed with a paid developer certificate, so the first start needs one extra step:

- **Windows:** if SmartScreen appears, click **More info**, then **Run anyway**.
- **Mac:** open the app once and close the message. Then go to **System Settings > Privacy & Security** and click **Open Anyway** (on macOS 10.14, right-click the app and choose **Open**).

## Use it

1. Drop your copy of the game on the window: the `.iso` of the disc, the `.7z` or `.zip` it came in (no need to unpack anything), or the folder it is in.
2. Choose where to save.
3. Click **Get Source**.

Aftershock checks that it is the right version of the game, writes the source, takes the game's data from your copy, and checks what it saved. Unpacking a `.7z` takes the longest, a few minutes. The finished folder is about 2.9 GB, or 70 MB without the disc's files. From an archive you need about 5.5 GB of free space while it runs.

## Which copy it needs

The North American version 1.00, SLUS-20561, without patches. The Japanese version, the European one (*SOS: The Final Escape*) and discs with an undub or a translation are turned away. To check a copy yourself: the program file on the disc, `SLUS_205.61`, is 2,416,488 bytes long and has the SHA-256 `89f851c7a6fa84245f6d0fb32bc78ce856d34b3252526670c13c789013aebc75`.

There is also a command line: `java -jar aftershock.jar GAME FOLDER [--no-disc-files]`.

## What you get

A folder named `Disaster Report source`:

- `main/`: the game itself in C, 5,087 functions
- `levels/`: the code of the 71 levels, 3,201 different functions
- `library/`: the Sony library functions that are part of the program
- `vector/`: the programs of the PS2's graphics chip, as C++
- `iop/`, `iop-system/`: the sound driver and the other programs of the PS2's second processor
- `formats/`: a description of every kind of file on the disc, and programs (Python) that turn them into PNG, glTF, WAV, MIDI and text
- `tests/`, `functions.tsv`: how each function was compared with the original
- `data/`: the game's program, level and disc files, from your copy
- `README.md`, `INDEX.md`: how to read it, how it is laid out, and what a port has to add

It is the source of the PlayStation 2 game only, not a version that runs on a computer. There are no fixes, no additions and nothing for other consoles in it.

## How it works

A program cannot turn machine code into this source on its own. The decompilation was done once, partly by hand, and compared with the original function by function. Aftershock carries the finished source in `source.pack`, locked with a key that is worked out from the whole of the game's program file. Without your copy of the game, neither the app nor anyone else can read it. The game's data (its models, pictures, levels, sound and movies) is not in the app at all; it is taken from your copy.

Of the 9,188 functions of the main program, its libraries and the levels, 8,515 did the same as the original in tests that compared every instruction. The rest could be compared only partly, or only while playing. The game was also played through 23 routes to every ending, on the original code and on the C side by side, with the same result. That was done in a stand-in for the PS2, not on a real one. `INDEX.md` in the source has the details and what the tests do not show.

## Build it yourself

On GitHub: put these files in a repository and push. The **Build** action makes the three apps, and you find them under **Actions** as artifacts. A tag such as `v1.0.0` also makes a release with the three downloads.

On your own computer, with a JDK 17 or newer:

```
packaging/build.sh        the app for this computer, in build/dist
packaging/build.sh jar    only the .jar, in build/app
packaging/build.sh both JDK    on an Intel Mac: also the app for Apple silicon, in build/dist-arm64
                               (JDK is the Contents/Home of a JDK for Apple silicon)
```

If you change the source and want to pack it again:

```
java -jar build/app/aftershock.jar --seal GAME "Disaster Report source" src/main/resources/aftershock/source.pack
```

## Rights

Disaster Report belongs to its owners. This project is not connected with Irem, Agetec, Granzella or Sony, and none of them has approved it. The app's own code is under the MIT licence (`LICENSE`); the libraries it uses are listed in `docs/THIRD-PARTY.md`.

Decompilation and app by Arial-Bold on GitHub.
