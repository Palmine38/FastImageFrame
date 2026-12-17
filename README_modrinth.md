# Fast FrameRate
*Formerly **Fast ImageFrames**.*


**Makes item frames and map walls much faster (up to 50x), without changing how they look.**

![64x36 wall on Minecraft 26.3 with Fast FrameRate 1.10.1. Enchanted shields: Vanilla 26 FPS, Fabulously Optimized 34 FPS, FO + Fast FrameRate 835 FPS. 1080p images with ImageFrame Client: 13, 17 and 938 FPS.](https://raw.githubusercontent.com/Palmine38/FastImageFrame/main/images/showcase-landscape.png)

Big map art walls, shops, storage rooms and bases with many item frames can lower your FPS a lot on many servers.
Fast FrameRate is a **client-side Fabric mod** that helps with this. Put it in your `mods` folder and that's all: you
don't need to install anything on the server, and the image on screen stays the same. Every feature is checked against
vanilla screenshots. It works on any server and in singleplayer.

> Do you play on a server with the [ImageFrame](https://modrinth.com/plugin/imageframe) plugin by
> [LOOHP](https://modrinth.com/user/LOOHP)? Fast FrameRate can also show its HD images, together with
> [ImageFrame Client](https://modrinth.com/mod/imageframeclient), and it fixes the incompatibility between ImageFrame
> Client and ImmediatelyFast.

## In short

- **Map walls with very few draw calls**: maps are put in big atlases. Walls that don't change are drawn once, then
  reused from video memory, with or without a shader pack.
- **Item frames too**: blocks, tools, enchanted items, banners, shields, compasses, clocks... Normal and glow frames
  both work, and frames hidden behind blocks are skipped.
- **Animated images keep their speed**: ImageFrame GIFs stay baked while they play.
- **HD images**: drawn at the resolution that their size on screen needs, and cached in RAM and on disk for each server.
- **Sharper map previews** in inventory tooltips, and optional smooth maps when seen at an angle.

Found a bug or have a suggestion? DM me on [Discord](https://discord.com/users/852481562288062504).

## What it does

### Item frames and maps

- **Map atlas**: map textures are packed into a few large textures, so a whole wall of maps is drawn in a handful of
  draw calls instead of one per map.
- **Baked map walls**: frames that don't change are drawn once and replayed like terrain, instead of being processed
  one by one every frame. Frames are checked several times per second and rebuilt as soon as something changes. Baked
  walls stay in video memory and are drawn straight from there, with or without a shader pack (on 1.21.6 and later).
- **Animated images (ImageFrame GIFs)** stay baked while they play: only the texture coordinates are swapped.
- **Baked item frames**: frames holding any item (blocks, tools, enchanted items, banners,
  shields, compasses, clocks...) are baked too. Heavy items such as patterned shields and banners are drawn as fast as
  a plain block: 576 patterned enchanted shields on 26.3, 117 FPS vanilla, 1670 FPS with Fast FrameRate.
- **Lighter frame model**: the edges between two frames and the back of the frames are not drawn when they can't be
  seen. Resource packs that change the frame (invisible frames...) are respected.
- **Hidden frames are skipped**: frames behind blocks are not drawn, baked or not, using the game's (or Sodium's)
  visibility plus a block by block test.
- **Smoother ticks**: frame checks run at the start of rendered frames instead of in the game tick (ticks twice
  as short on a big wall).
- **Glow item frames too**: normal and glow item frames are optimized the same way, and a change of light (torches,
  dynamic lights) does not rebuild anything.
- **No useless map updates**: the game no longer rebuilds a whole map texture when a packet only moves markers.
- **Smooth maps at an angle** (setting, off by default, strength 1 to 4): maps get mipmaps like block textures. Seen
  from the side or from far away they stay smooth instead of shimmering when you move (9 times less shimmer in the
  test at strength 4). When a map is bigger on screen than its image, it looks the same as before. No FPS cost on map
  walls; maps repainted all the time cost a little CPU.

### ImageFrame HD images

With [ImageFrame Client](https://modrinth.com/mod/imageframeclient) installed, or on its own (see below), Fast
FrameRate handles the HD images of the ImageFrame plugin:

- **HD images without ImageFrame Client**: when ImageFrame Client is not installed, Fast FrameRate talks to the
  ImageFrame plugin itself and shows the HD images on its own, for example on a Minecraft version ImageFrame Client is
  not out for yet. The map previews in the inventory still need ImageFrame Client.

- **Identical images loaded once**: maps showing the same HD picture share one copy in memory (a wall of 48
  repeated tiles: 48 atlas places instead of 2304, about 10% faster).
- **Level of detail**: each image is drawn at the resolution its size on screen needs. Far images use no video memory
  of their own, near ones get sharper.
- **Cache in RAM and on disk**, one folder per server: images show up instantly next time you join, without being
  downloaded again (only when the map still matches).
- **Smart downloads**: images are requested in the order they appear, a few at a time, refusals are retried.
- **Map previews in the inventory** (setting, on by default): the previews of maps and combined images in ImageFrame
  Client tooltips are drawn by Fast FrameRate, with the HD image when there is one, shrunk smoothly to the exact
  pixels of your screen instead of a pixelated, shimmering copy, and as one picture for a whole combined image. Maps
  showing banner or explorer markers keep the ImageFrame Client preview.

## Measured gains

In-game test, 854x480 window, RTX 4060 laptop, Minecraft 1.21.8:

| Scene | Vanilla | Fast FrameRate |
|---|---|---|
| Wall of 1600 maps (40x40) | 13 FPS | 725 FPS |
| Wall of 1600 HD maps with ImageFrame Client | 18 FPS | 656 FPS |
| Animated wall, 400 maps, one image per tick | 60 FPS | 687 FPS |
| 400 item frames holding 12 kinds of items | 94 FPS | 512 FPS |

On a real Paper server with a wall of 2160 HD images (4000 px each): about 30 FPS with ImageFrame Client alone,
about 800 FPS with Fast FrameRate.

## Compatibility
- Minecraft **1.21.4 to 1.21.11** and **26.1 to 26.4** on Fabric, with OpenGL or Vulkan.
- **Sodium**, **Lithium**, **Iris**, even with shader packs, **ImmediatelyFast**, **Entity Culling**, **FerriteCore**, **ETF**, **EMF**, etc. (it should be compatible with every mod).

## Known incompatibilities
- None

## Settings

Everything can be turned on and off from **Mod Menu**, one page per group of settings, every option explained in its
tooltip. English and French.

## License

LGPL-3.0. Source code: https://github.com/Palmine38/FastImageFrame
