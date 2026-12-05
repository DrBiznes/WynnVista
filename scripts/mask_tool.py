#!/usr/bin/env python3
"""Read a block mask recorded by the development-only MaskDump (see docs/TERRAIN_MASKS.md).

  info     layout, coverage, and how the filled blocks are spread over height
  preview  top-down pictures: highest block, lowest block, and number of separate layers per column
  reduce   the 2D texture the world effects read (see "Reduced map" in docs/TERRAIN_MASKS.md)

Needs numpy and Pillow.
"""

import argparse
import gzip
from pathlib import Path
import struct

import numpy as np
from PIL import Image

MAGICS = (b"WVMASK1\n", b"WVMASK2\n")  # the second adds the leaves layer
DISTANCE_SCALE = 4  # the reduced map stores the distance into the void in quarter blocks
FALL_FOOT = 2       # a waterfall into the void reaches down to this height or lower
FALL_HEIGHT = 8     # and is at least this many blocks of water high
FALL_REACH = 16     # blocks around a waterfall over which the reduced map's alpha falls from 255 to 0


class Mask:
    def __init__(self, path: Path):
        with gzip.open(path, "rb") as f:
            magic = f.read(len(MAGICS[0]))
            if magic not in MAGICS:
                raise SystemExit(f"{path} is not a WVMASK file")
            self.min_x, self.min_y, self.min_z, self.size_x, self.size_y, self.size_z = struct.unpack(">6i", f.read(24))
            chunks = (self.size_x // 16) * (self.size_z // 16)
            self.recorded = np.frombuffer(f.read(chunks), np.uint8).reshape(self.size_z // 16, self.size_x // 16)
            count = self.size_x * self.size_y * self.size_z
            size = (count + 7) // 8
            shape = (self.size_y, self.size_z, self.size_x)
            # [y, z, x], True where a block is filled.
            self.solid = np.unpackbits(np.frombuffer(f.read(size), np.uint8), bitorder="little")[:count].reshape(shape).astype(bool)
            self.fluid = np.unpackbits(np.frombuffer(f.read(size), np.uint8), bitorder="little")[:count].reshape(shape).astype(bool)
            # Leaves, a subset of solid; none in a WVMASK1 file, which did not record them.
            if magic == MAGICS[1]:
                self.leaves = np.unpackbits(np.frombuffer(f.read(size), np.uint8), bitorder="little")[:count].reshape(shape).astype(bool)
            else:
                self.leaves = np.zeros(shape, bool)


def cmd_info(mask: Mask, args) -> None:
    print(f"x {mask.min_x}..{mask.min_x + mask.size_x - 1}, y {mask.min_y}..{mask.min_y + mask.size_y - 1}, "
          f"z {mask.min_z}..{mask.min_z + mask.size_z - 1}")
    print(f"chunks recorded: {int(mask.recorded.sum())} / {mask.recorded.size}")
    missing = np.argwhere(mask.recorded == 0)
    for cz, cx in missing[:20]:
        print(f"  missing chunk at block {mask.min_x + cx * 16 + 8}, {mask.min_z + cz * 16 + 8}")
    print(f"visible blocks: {int(mask.solid.sum()):,}; fluid blocks: {int(mask.fluid.sum()):,}; "
          f"leaves: {int(mask.leaves.sum()):,}")
    any_solid = mask.solid.any(axis=0)
    print(f"columns with no block at all (void): {100 * (1 - any_solid.mean()):.1f}%")
    per_level = mask.solid.sum(axis=(1, 2))
    levels = np.nonzero(per_level)[0]
    print(f"lowest block y {mask.min_y + levels[0]}, highest y {mask.min_y + levels[-1]}")
    cumulative = np.cumsum(per_level) / per_level.sum()
    for share in (0.001, 0.01, 0.05, 0.25, 0.5, 0.75, 0.95, 0.99):
        print(f"  {share * 100:5.1f}% of blocks are at or below y {mask.min_y + int(np.searchsorted(cumulative, share))}")
    print("blocks per 16 levels:")
    for start in range(0, mask.size_y, 16):
        total = int(per_level[start:start + 16].sum())
        if total:
            print(f"  y {mask.min_y + start:4d}..{mask.min_y + start + 15:4d}  {total:>11,}")


def cmd_preview(mask: Mask, args) -> None:
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    any_solid = mask.solid.any(axis=0)
    top = mask.size_y - 1 - np.argmax(mask.solid[::-1], axis=0)
    bottom = np.argmax(mask.solid, axis=0)
    # A layer starts wherever a filled block has an empty one beneath it.
    starts = mask.solid.copy()
    starts[1:] &= ~mask.solid[:-1]
    layers = starts.sum(axis=0)
    span = max(1, mask.size_y - 1)
    for name, values in (("top", top), ("bottom", bottom)):
        grey = np.where(any_solid, 40 + values * 215 // span, 0).astype(np.uint8)
        Image.fromarray(grey).save(out / f"{args.name}_{name}.png")
    Image.fromarray(np.minimum(layers * 40, 255).astype(np.uint8)).save(out / f"{args.name}_layers.png")
    written = f"{args.name}_top.png, {args.name}_bottom.png, {args.name}_layers.png"
    if mask.leaves.any():
        # The highest block that is not leaves: ground, buildings, and the trunks and boughs of trees.
        wood = mask.solid & ~mask.leaves
        wood_top = mask.size_y - 1 - np.argmax(wood[::-1], axis=0)
        grey = np.where(wood.any(axis=0), 40 + wood_top * 215 // span, 0).astype(np.uint8)
        Image.fromarray(grey).save(out / f"{args.name}_wood.png")
        written += f", {args.name}_wood.png"
    print(f"wrote {written} to {out}")
    print(f"columns with 2 or more layers: {100 * (layers >= 2).mean():.1f}%, 4 or more: {100 * (layers >= 4).mean():.1f}%")


def distance_to(target: np.ndarray, limit: float) -> np.ndarray:
    """Blocks from each column to the nearest column of `target` (3-4 chamfer), 0 on those, at most `limit`."""
    distance = np.where(target, np.float32(0), np.float32(limit * 3))
    while True:
        padded = np.pad(distance, 1, constant_values=limit * 3)
        best = distance
        for dz in (-1, 0, 1):
            for dx in (-1, 0, 1):
                if dz or dx:
                    step = 4 if dz and dx else 3
                    best = np.minimum(best, padded[1 + dz:1 + dz + distance.shape[0], 1 + dx:1 + dx + distance.shape[1]] + step)
        if np.array_equal(best, distance):
            return np.minimum(distance / 3, limit)
        distance = best


def cmd_reduce(mask: Mask, args) -> None:
    solid = mask.solid
    height = mask.size_y
    void = ~solid.any(axis=0)
    lowest = np.argmax(solid, axis=0)
    # Top of the lowest unbroken run of blocks in each column: the first empty block above the lowest one.
    above = np.arange(height)[:, None, None] > lowest[None]
    run_top = np.where((~solid & above).any(axis=0), np.argmax(~solid & above, axis=0), height) - 1
    # A block of that run has a face towards the void where a neighbouring column is still empty at its
    # height, that is, below the neighbour's lowest block. Columns outside the box count as filled.
    open_below = np.pad(np.where(void, height, lowest), 1, constant_values=0)
    reach = np.zeros_like(lowest)
    for dz in (-1, 0, 1):
        for dx in (-1, 0, 1):
            reach = np.maximum(reach, open_below[1 + dz:1 + dz + mask.size_z, 1 + dx:1 + dx + mask.size_x])
    exposed_to = np.minimum(run_top, np.maximum(reach - 1, lowest)) + 1
    distance = distance_to(~void, 255 / DISTANCE_SCALE)
    # A waterfall into the void: water standing at least FALL_HEIGHT blocks high on the bottom of the world.
    fluid = mask.fluid
    foot = np.argmax(fluid, axis=0)
    over = np.arange(height)[:, None, None] > foot[None]
    fall_top = np.where((~fluid & over).any(axis=0), np.argmax(~fluid & over, axis=0), height)
    falls = fluid.any(axis=0) & (foot + mask.min_y <= FALL_FOOT) & (fall_top - foot >= FALL_HEIGHT)
    near_fall = 1 - distance_to(falls, FALL_REACH) / FALL_REACH

    out = np.zeros((mask.size_z, mask.size_x, 4), np.uint8)
    out[..., 0] = np.where(void, 0, np.clip(exposed_to + mask.min_y, 1, 255))
    out[..., 1] = np.where(void, 255, np.clip(lowest + mask.min_y, 0, 254))
    out[..., 2] = np.round(distance * DISTANCE_SCALE)
    out[..., 3] = np.round(near_fall * 255)
    path = Path(args.out)
    path.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(out, "RGBA").save(path, optimize=True)
    print(f"wrote {path}: {mask.size_x} x {mask.size_z}, {path.stat().st_size:,} bytes")
    print(f"origin x {mask.min_x}, z {mask.min_z}; void columns {100 * void.mean():.1f}%, "
          f"widest gap {2 * distance.max():.0f} blocks, waterfall columns {int(falls.sum())}; "
          f"water outside any block column {int((fluid & ~solid).any(axis=0).sum())}")


def components(mask: np.ndarray) -> tuple[np.ndarray, int]:
    """Labels the 8-connected groups of True columns from 1; 0 elsewhere. Returns the labels and their number."""
    labels = np.zeros(mask.shape, np.int32)
    size_z, size_x = mask.shape
    count = 0
    for z0, x0 in zip(*np.nonzero(mask)):
        if labels[z0, x0]:
            continue
        count += 1
        labels[z0, x0] = count
        stack = [(z0, x0)]
        while stack:
            z, x = stack.pop()
            for zz in range(max(z - 1, 0), min(z + 2, size_z)):
                for xx in range(max(x - 1, 0), min(x + 2, size_x)):
                    if mask[zz, xx] and not labels[zz, xx]:
                        labels[zz, xx] = count
                        stack.append((zz, xx))
    return labels, count


def box_blur(values: np.ndarray, radius: int) -> np.ndarray:
    """Mean over a square of side 2 * radius + 1 around each column; the edge columns are repeated outward."""
    out = values.astype(np.float32)
    for axis in (0, 1):
        pad = [(0, 0), (0, 0)]
        pad[axis] = (radius + 1, radius)
        total = np.cumsum(np.pad(out, pad, mode="edge"), axis=axis)
        span = 2 * radius + 1
        out = (np.take(total, np.arange(span, total.shape[axis]), axis=axis)
               - np.take(total, np.arange(0, total.shape[axis] - span), axis=axis)) / span
    return out


# The Mistwoods' mist (MistwoodsMist): the levels its map is cut at.
MIST_TOP = 165              # the mist's top over the middle of the woods: in the crowns of the giant trees
MIST_CANOPY = 102           # leaves below this are the lower canopy, which is what makes a place part of the woods
MIST_FOREST_BLUR = 20       # blocks over which the cover of leaves is averaged to find the woods
MIST_FOREST_COVER = 0.12    # share of columns under leaves above which a place is in the woods
MIST_FADE = 48              # blocks past the woods' edge over which the mist thins to nothing
MIST_SINK = 70              # blocks its top has come down by where it has
# The wall and the castles that part the woods from Hyloch and the highlands, as a line through them from west
# to east, x and z: the two towers beside the citadel, the castle north of Aldwell, the wall and the castle at
# its east end, then north along that castle's east side: the woods east of it run on behind the wall there.
# The mist lies south of the line.
MIST_NORTH = ((-1728, -849), (-1375, -849), (-1325, -867), (-1268, -867), (-1257, -910), (-1243, -931),
              (-1190, -931), (-1165, -938), (-1124, -945), (-1118, -1040), (-913, -1040))
# The industrial wall between the woods and Timasca, which runs south from the citadel's gate, as a line
# through it from north to south, z and x. North of z -665 the citadel itself is the border. The mist lies
# east of the line. It runs along the middle of the wall's walkway, which is 8 blocks wide, except from z -572
# to the bend, where mist goes over: there it runs along the walkway's edge on the woods' side, so that the
# blocks over which a fall is level (LIP in mistwoods_mist.fsh) are the walkway, and its face drops from the
# walkway's edge on Timasca's side. With the line in the middle there too, until 2026-12-03, the mist was level
# to 3 blocks past the foot of the wall and fell in front of it (live server).
# The bend: the wall runs straight on to z -508, turns east there for 12 blocks, and goes on south with its
# walkway at x -1626 to -1620. The line keeps to the walkway's edge as far as the wall's south face and
# crosses to the middle of the next walkway along that face. Until later on 2026-12-03 it left the edge at
# z -520, where the fall ended too: 12 blocks short of the wall's end, and thinned out over the 12 before
# that (the maintainer on the live server).
MIST_WEST = ((-1040, -1728), (-666, -1728), (-664, -1637), (-580, -1636.4167), (-572, -1632), (-508, -1632),
             (-507, -1624), (-465, -1624))
# Blocks of each of those lines, north and west, from where a castle ends over which the height the mist is
# held at comes down to the wall's; what stands over the wall there pours over it: a mistfall. 0: none. Not
# used: the industrial wall had one beside the citadel, over Timasca's main gate, which is to stay clear.
MIST_EASE = (0, 0)
# The most blocks more than MIST_CREST the mist stands over a wall right beside the castle, on its way down to
# the wall's height over MIST_EASE. With the castle's own height, as first tried, it stood 9 to 17 blocks over
# the wall and buried the buildings behind it.
MIST_EASE_HEAD = 6
# Stretches where mist goes over whatever the rule for spills says, placed by hand: the line (0 north, 1 west),
# the stretch along it (x for the north line, z for the west), the blocks more than MIST_CREST the mist stands
# over the line there, the blocks past the line it reaches, and the blocks it is deep where it lies on the
# ground right behind the line; then the blocks past the line over which it keeps the stretch's width, and the
# blocks it widens by on either side with every block after that (0: it does not fan out, and is shaped as any
# spill is). Hyloch's mistfall: the gate between the two towers beside the citadel, into Highlands Gate, with
# the edge of each tower. By the rule nothing spills there: the stretch is narrower than MIST_SPILL_NARROW, and
# Hyloch stands higher than its wall. The towers are 30 blocks deep: between them the mist is as wide as the
# gate, behind them it fans out over the road and ends in a pool (see MIST_POOL_*). As first tried it kept its
# width for all of its 85 blocks and read as a chute. Two more on Hyloch's side, which do not fan out: over
# the bank east of the towers, and over the wall east of the castle north of Aldwell, where the ground behind
# it is 10 blocks lower. And the industrial wall's: the 63 blocks of the high wall south of Timasca's main
# gate, from z -572 to the wall's corner at the bend, with nothing over the gate itself.
# Its reach is from the line, which there is 4 blocks further from Timasca than the middle of the wall.
# The fourth number is the blocks the mist stands over the crest of what it goes over there, and a ninth is
# the height it goes over at where that crest cannot be measured (0: measured). The crest is one height for
# the whole stretch, so the mist lies on the wall as a level pool, a few blocks deep, before it goes over: of
# the rows of blocks along the stretch, from MIST_LIP_ROWS[0] blocks inside the line to MIST_LIP_ROWS[1] past
# it, the highest, each row by its middle block, and without what is one block thick (see thick_top): the
# industrial wall's walkway has a chain-link fence on it, 5 blocks high, which mist goes through, and with the
# fence as the crest the mist lay 6 to 8 blocks over the walkway, on top of the fence (live server). Until 2026-12-03 the number was added to the height of the
# line (the highest block within 4 of it, evened out) and to MIST_CREST: over the industrial wall, whose
# walkway is at y 73 to 75 under a parapet to y 79, the mist stood to y 87 to 91, and between the two towers,
# where the line's height is the towers', to y 100 over a road at y 63: a pillar. The gate is given its
# height: over the arch between the towers, at y 77.
# The industrial wall's pool is 5.5 blocks deep, to the top of the fence (3.5 until later on 2026-12-03: too thin
# on the wall, the maintainer on the live server).
# A tenth is the blocks from the stretch's far end (east on the north line, south on the west) over which the
# mist comes to its full density, where that is not MIST_SPILL_SIDE (0: it is): the industrial wall's fall ends
# at the wall's corner, at once, and is as deep on the wall there as along it: the wall past the corner, over
# which nothing goes, does not draw it down. Its reach is 36, some 25 blocks with the lobes: the foot of the
# wall's face. With 56 its far end lay under a house on stilts, in lumps (the maintainer, 2026-12-03).
MIST_FALLS = ((0, -1407, -1390, 3, 78, 16, 26, 0.75, 80, 0),
              (0, -1368, -1334, 3, 54, 14, 0, 0, 0, 0),
              (0, -1216, -1186, 3, 54, 14, 0, 0, 0, 0),
              (1, -572, -509, 4.5, 36, 14, 0, 0, 0, 2))
MIST_LIP_ROWS = (8, 5)
MIST_FALL_FLAT = 22         # blocks into the woods from a stretch that spills over which the mist's top is level
MIST_FALL_STAND = (0, 2.5)  # blocks it stands over the height the mist goes over at, behind such a stretch of the north
                            # line and of the west: the body has no skin, so with its top at the pool's it looked lower
                            # behind the industrial wall than the pool on the wall (the maintainer, 2026-12-03)
MIST_FALL_STAND_OVER = 8    # blocks from the line over which it comes to that: at the wall it is level with the pool
MIST_FALL_DRAIN = (1.5, 1.2)  # blocks it rises per block after the level stretch, behind the north line and the west (1.5
                            # until 2026-12-03: too steep behind the industrial wall), up to what the wall would hold it at without a fall:
                            # a fall draws the mist down around itself, not over the whole of the woods
MIST_FALL_WIDEN = (6, 25)   # blocks of wall past the end of a mistfall its mist has spread to, the second number of
                            # blocks past the wall: a fall is wider at its foot than at its lip
MIST_FAN_ROUND = 0.45       # share of its reach a fan is shorter by at its sides than in its middle: a round end
MIST_FAN_SIDE = 0.5         # share of a fan's half width, from its side inward, over which its mist comes to its full density
MIST_BORDER_FADE = 8        # blocks inside those lines over which the mist comes to its full density where none spills
MIST_BORDER_RISE = 0.35     # blocks the mist's top rises per block into the woods, at a wall on those lines
MIST_BORDER_STEEPEN = 0.0065  # and how much more per block with every block from the wall
MIST_BORDER_FREE = 140      # a castle this high holds the mist at any height, and nothing spills over it
MIST_CALM = 30              # blocks from a wall on those lines within which the billows are damped
MIST_CALM_SHARE = 0.25      # of the green channel's range that tells how near such a wall is; the rest is the spill
MIST_CREST = 4              # blocks the mist stands over the top of a wall it spills over
MIST_SPILL_REACH = 44       # blocks past a wall within which the spilt mist has thinned to nothing, at most
MIST_SPILL_SHORT = 0.5      # share of that reach its shortest lobes have
MIST_SPILL_LOBE = 22        # blocks of wall from one lobe of spilt mist to the next
MIST_SPILL_CURVE = 9        # blocks past a wall at which the reach of spilt mist is worked out as if its top dropped
                            # by a block per block; the plunge itself is the shader's (LIP and PLUNGE there)
MIST_SPILL_FAR = 96         # blocks past a wall at which the green channel is full: FALL_FAR in mistwoods_mist.fsh
MIST_SPILL_THICK = 7        # blocks it is deep where it lies on the ground right behind the wall
MIST_SPILL_SOURCE = 8       # blocks from the wall within which there must be woods for mist to spill there
MIST_SPILL_BEHIND = (6, 14)  # blocks past the line between which the ground has to be lower than the wall
MIST_SPILL_DROP = 4         # by this many blocks
MIST_SPILL_WALL = 110       # mist spills over nothing higher than this: the castles' lower wings are not walls
MIST_SPILL_RUN = 12         # blocks of line over which what spills and what does not is evened out
MIST_SPILL_NARROW = 24      # a stretch of line shorter than this does not spill: its mist would be a sheet
MIST_SPILL_SIDE = 12        # blocks from the end of a stretch that spills over which its mist comes to its full density
# Spilt mist lies on the ground, not on what stands on it: its bed is no higher than this many blocks over the
# lowest column within MIST_SPILL_GROUND[0] blocks, by line, north and west (0: on whatever is there, roofs
# too). Timasca is built up to its wall: with the roof as the bed, a house on stilts 25 blocks from the wall
# had mist under it up to the height it came over the wall at, as if the fall were the house's (the maintainer
# on the live server, 2026-12-03).
MIST_SPILL_STANDS = (0, 8)
MIST_SPILL_GROUND = (6, 3)   # and the blocks that lowest column's height is then averaged over
MIST_SPILL_RIM = 4          # blocks outside spilt mist's outline over which the green channel still counts the blocks past the wall
MIST_TOP_REST = 8           # of 255 of the outline from which the blue channel holds the rest of the top over whole blocks
MIST_TOP_NEAR = 72          # blocks from a wall within which it does so inside the woods: the calm mist, and the stretch a fall drains
MIST_CLEAR = 127           # blocks up to which the map tells how far a column outside the mist is from it
MIST_BORDER_EVEN = 12       # blocks of line over which the height of what it runs through is averaged
MIST_SMOOTH = 6             # blocks the top is averaged over, twice, inside the lines
# Mistpools: mist under a block deep that lies on the ground past the borders, around where mist has come over.
MIST_POOL_REACH = 46        # blocks over level ground a pool spreads from spilt mist
MIST_POOL_FALL = 95         # and from the foot of a mistfall
MIST_POOL_CLIMB = 0.22      # share of a pool lost with every block the ground rises on its way; it runs down freely
MIST_POOL_SOURCE = 0.12     # share of spilt mist above which a column feeds a pool
MIST_POOL_FLOOR = 28        # no pool on ground lower than this: FLOOR in mistwoods_mist.fsh, the bottom of the effect's box
MIST_POOL_LOW = (5, 2)      # a pool lies only on ground no more than the second number of blocks higher than the lowest
                            # within the first: not on a roof, a wall or a tree
MIST_POOL_PLANT = (2, 7, 2)  # a column is a plant on the ground, not ground, where within the first number of blocks
                            # around it the column with this many lower ones (counted from 0) is lower by at most the third
MIST_POOL_EVEN = 2          # blocks the ground under a pool is averaged over, twice, among low columns
MIST_POOL_LINE = (1.0, 0.3)  # how much of a pool there is at spilt mist that came over the north line and the west:
                            # Timasca is built up to the wall, and the pools are Hyloch's
# Places where the woods end without a wall and the mist itself feeds a pool, placed by hand: a box, x and z
# from and to, how much of a pool there is where the mist stands on the ground, the blocks over level ground
# it spreads, and the share of it lost with every block the ground rises. Inside the box a pool may lie inside
# the lines too. East of the castle at the east end of Hyloch's wall the woods run on north into a hollow, with
# no wall: the mist sinks into the ground at the hollow's rim and is cut at the line beside the castle, and
# ended at once on the lawn north of the castle, at y 69 to 71, 3 to 10 blocks over the hollow's floor (the
# maintainer on the live server, 2026-12-04). The mist at that rim stands higher than the lawn, so the pool
# loses little on its way up to it.
MIST_POOL_SEEPS = ((-1160, -1036, -1040, -950, 1.0, 50, 0.06),)
MIST_POOL_SEEP_OVER = 0.5   # blocks the mist's top stands over the ground where it feeds such a pool
MIST_POOL_SEEP_UNDER = (1, 7)  # blocks of mist over the ground between which a pool inside the lines goes out
                            # under all of the mist: it could not be seen there


def smooth_step(values: np.ndarray) -> np.ndarray:
    values = np.clip(values, 0, 1)
    return values * values * (3 - 2 * values)


def line_noise(count: int, wavelength: float, seed: int) -> np.ndarray:
    """Smooth noise, 0..1, along `count` blocks of line, with one value every `wavelength` blocks."""
    knots = np.random.default_rng(seed).random(int(count / wavelength) + 3)
    at = np.arange(count) / wavelength
    first = at.astype(int)
    return knots[first] + (knots[first + 1] - knots[first]) * smooth_step(at - first)


def blur_within(values: np.ndarray, within: np.ndarray, radius: int) -> np.ndarray:
    """`values` averaged twice over `radius` blocks, among the columns of `within` only; 0 far from them."""
    weight = box_blur(box_blur(within, radius), radius)
    total = box_blur(box_blur(np.where(within, values, 0), radius), radius)
    return np.where(weight > 1e-4, total / np.maximum(weight, 1e-4), 0)


def thick_top(top: np.ndarray) -> np.ndarray:
    """
    `top`, each column's highest block, without what is one block thick: a fence, a pole, a lone post. Each
    column gets the highest level that some square of 2 by 2 columns around it reaches as a whole.
    """
    out = np.pad(top, ((0, 1), (0, 1)), mode="edge")
    out = np.minimum(np.minimum(out[:-1, :-1], out[1:, :-1]), np.minimum(out[:-1, 1:], out[1:, 1:]))
    out = np.pad(out, ((1, 0), (1, 0)), mode="edge")
    return np.maximum(np.maximum(out[:-1, :-1], out[1:, :-1]), np.maximum(out[:-1, 1:], out[1:, 1:]))


def cmd_reduce_mistwoods(mask: Mask, args) -> None:
    """The Mistwoods' map: the mist's top and outline (see "Mistwoods map" in docs/TERRAIN_MASKS.md)."""
    solid = mask.solid
    wood = solid & ~mask.leaves
    height, size_z, size_x = solid.shape

    # The woods: where leaves cover the ground, as one piece with its clearings filled in. Only the lower
    # canopy counts: the cherry trees of Hyloch stand on higher ground beside the woods.
    canopy = mask.leaves[:MIST_CANOPY - mask.min_y].any(axis=0)
    cover = box_blur(box_blur(canopy, MIST_FOREST_BLUR), MIST_FOREST_BLUR)
    labels, count = components(cover > MIST_FOREST_COVER)
    sizes = np.bincount(labels.ravel(), minlength=count + 1)
    sizes[0] = 0
    woods = labels == np.argmax(sizes)
    outside, _ = components(np.pad(~woods, 1, constant_values=True))
    woods = outside[1:-1, 1:-1] != outside[0, 0]

    # The two borders drawn by hand. `inside` is the distance into the woods from the nearer of them, negative
    # past it.
    xs, zs = mask.min_x + np.arange(size_x) + 0.5, mask.min_z + np.arange(size_z) + 0.5
    north = np.interp(xs, [x for x, _ in MIST_NORTH], [z for _, z in MIST_NORTH])
    west = np.interp(zs, [z for z, _ in MIST_WEST], [x for _, x in MIST_WEST])
    inside = np.minimum((zs[:, None] - north[None]) / np.sqrt(1 + np.gradient(north) ** 2)[None],
                        (xs[None] - west[:, None]) / np.sqrt(1 + np.gradient(west) ** 2)[:, None])
    woods_within = woods & (inside > 0)

    # What each line runs through, cell by cell: the height of a wall or castle, or of bare ground where there
    # is neither. It is the middle one of 21 blocks of line, so that a tree beside the wall or a gap in its
    # battlements does not count. A castle of MIST_BORDER_FREE or more holds the mist at any height; the rest
    # are walls, whose height is evened out along the line among themselves, since every step in it would show
    # as a crease running into the woods, and a castle's height averaged into a wall's would stand the mist
    # high over the wall beside it.
    wood_top = np.where(wood.any(axis=0), height - 1 - np.argmax(wood[::-1], axis=0), 0) + mask.min_y
    stout = thick_top(wood_top)
    near_woods = distance_to(woods_within, MIST_SPILL_SOURCE) < MIST_SPILL_SOURCE
    line_z, line_x, line_top, line_castle, line_ease, line_fall, line_lobe, line_far, line_deep, line_fan, line_of, line_level, line_ends = [], [], [], [], [], [], [], [], [], [], [], [], []
    for index, line in enumerate(([(x, z) for x, z in MIST_NORTH], [(x, z) for z, x in MIST_WEST])):
        cells = []
        for (x0, z0), (x1, z1) in zip(line, line[1:]):
            steps = int(max(abs(x1 - x0), abs(z1 - z0)))
            cells += [(round(z0 + (z1 - z0) * i / steps) - mask.min_z, round(x0 + (x1 - x0) * i / steps) - mask.min_x)
                      for i in range(steps)]
        cells = [(z, x) for z, x in cells if 4 < z < size_z - 5 and 4 < x < size_x - 5]
        tops = np.array([wood_top[z - 4:z + 5, x - 4:x + 5].max() for z, x in cells], np.float32)
        middle = np.median(np.lib.stride_tricks.sliding_window_view(np.pad(tops, 10, mode="edge"), 21), axis=1)
        castle = middle >= MIST_BORDER_FREE
        walls = box_blur((~castle)[None], MIST_BORDER_EVEN)[0]
        even = box_blur(np.where(castle, 0, middle)[None], MIST_BORDER_EVEN)[0] / np.maximum(walls, 1e-4)
        cell = np.arange(len(cells))
        # How far along the line a cell is from the nearest castle.
        far = np.minimum(cell - np.maximum.accumulate(np.where(castle, cell, -10 ** 6)),
                         np.minimum.accumulate(np.where(castle, cell, 10 ** 6)[::-1])[::-1] - cell)
        along = np.array([(x + mask.min_x) if index == 0 else (z + mask.min_z) for z, x in cells])
        fall = np.full(len(cells), -1, np.float32)
        far_to = np.zeros(len(cells), np.float32)
        deep = np.full(len(cells), MIST_SPILL_THICK, np.float32)
        fan = np.full(len(cells), -1, np.int32)
        level = np.zeros(len(cells), np.float32)
        ends = np.zeros(len(cells), np.float32)
        for number, (which, start, end, head, reach, thick, straight, spread, given, ending) in enumerate(MIST_FALLS):
            if which == index:
                stretch = (along >= start) & (along <= end)
                rows = []
                for k in range(-MIST_LIP_ROWS[0], MIST_LIP_ROWS[1] + 1):
                    # Past the line is north of the north line and west of the west one.
                    at = [(z - k, x) if index == 0 else (z, x - k) for (z, x), s in zip(cells, stretch) if s]
                    rows.append(np.median([stout[z, x] for z, x in at if 0 <= z < size_z and 0 <= x < size_x]))
                level[stretch] = given if given else max(rows) + head
                fall[stretch] = head
                far_to[(along >= start) & (along <= end)] = reach
                deep[(along >= start) & (along <= end)] = thick
                if spread > 0:
                    fan[(along >= start) & (along <= end)] = number
                ends[stretch & (along > 0.5 * (start + end))] = ending
        line_z += [z for z, _ in cells]
        line_x += [x for _, x in cells]
        line_top += list(np.where(castle, middle, even))
        line_castle += list(castle)
        line_ease += list(smooth_step(far / MIST_EASE[index]) if MIST_EASE[index] else np.ones(len(cells)))
        line_fall += list(fall)
        line_level += list(level)
        line_ends += list(ends)
        line_far += list(far_to)
        line_deep += list(deep)
        line_fan += list(fan)
        line_of += [index] * len(cells)
        line_lobe += list(line_noise(len(cells), MIST_SPILL_LOBE, 7 + index))
    line_z, line_x, line_top = np.array(line_z), np.array(line_x), np.array(line_top, np.float32)
    line_castle, line_ease, line_head = np.array(line_castle), np.array(line_ease, np.float32), np.array(line_fall)
    line_fall = line_head >= 0
    line_level = np.array(line_level, np.float32)
    line_far, line_deep = np.array(line_far, np.float32), np.array(line_deep, np.float32)
    line_lobe = np.array(line_lobe, np.float32)
    line_fan, line_of = np.array(line_fan), np.array(line_of)
    line_wall = ~line_castle

    # Every column's nearest cell of those lines.
    nearest = np.zeros((size_z, size_x), np.int32)
    columns = np.arange(size_x)
    for z in range(size_z):
        nearest[z] = np.argmin((line_z[:, None] - z) ** 2 + (line_x[:, None] - columns[None]) ** 2, axis=0)
    to_line = np.hypot(line_z[nearest] - np.arange(size_z)[:, None], line_x[nearest] - columns[None])
    # From here on `inside` is the distance from the lines themselves: what it was is far too small beside a
    # corner of a line.
    inside = np.where(inside > 0, np.maximum(to_line, 0.01), -to_line)
    edge = 1 - distance_to(woods_within, MIST_FADE) / MIST_FADE
    # How much mist there is on the woods' side of each cell.
    source = box_blur(edge * (inside > 0), 2)[line_z, line_x] / np.maximum(box_blur(inside > 0, 2)[line_z, line_x], 1e-4)

    # Mist spills by itself over a cell that is a wall, has woods right behind it and lower ground on its far
    # side for the mist to sink to; a castle the line runs through, or a terrace as high as the wall, has not.
    # The stretches that spill are then evened out over MIST_SPILL_RUN blocks of line. It also goes over where
    # a stretch was placed by hand, and where it is held higher than the wall beside a castle.
    ground = box_blur(wood_top, 3)
    behind = (inside <= 0) & (to_line >= MIST_SPILL_BEHIND[0]) & (to_line <= MIST_SPILL_BEHIND[1])
    highest = np.zeros(len(line_top), np.float32)
    seen = np.zeros(len(line_top), bool)
    np.maximum.at(highest, nearest[behind], ground[behind])
    seen[nearest[behind]] = True
    line_spills = (line_top <= MIST_SPILL_WALL) & near_woods[line_z, line_x] & seen & (highest < line_top - MIST_SPILL_DROP)
    run = np.lib.stride_tricks.sliding_window_view(np.pad(line_spills, MIST_SPILL_RUN // 2, mode="edge"), MIST_SPILL_RUN + 1)
    line_spills = run.mean(axis=1) > 0.5
    found = line_spills
    line_spills = found | line_fall | (line_wall & (line_ease < 0.98) & (source > 0.1))
    # How far along the line each cell is from the end of its stretch of spilling cells. A few cells that spill
    # make a sheet of mist a few blocks wide, which is left out; the others spill less towards their ends, so
    # that the spilt mist has no side.
    cell = np.arange(len(line_spills))
    before = np.maximum.accumulate(np.where(line_spills, -1, cell))
    after = np.minimum.accumulate(np.where(line_spills, len(cell), cell)[::-1])[::-1]
    line_spills &= (after - before - 1 >= MIST_SPILL_NARROW) | line_fall
    side = np.minimum(MIST_SPILL_SIDE, (after - before - 1) / 2.5)
    # A fan is narrow and keeps its width: a gate is as wide as it is.
    side = np.where(line_fan >= 0, np.minimum(side, 3), side)
    # Nor where a fall was given its own end.
    line_ends = np.array(line_ends, np.float32)
    side = np.where(line_ends > 0, line_ends, side)
    # Not towards an end that is a castle: there the mist leans on the castle.
    from_end = np.minimum(np.where(line_castle[before.clip(0)] & (before >= 0), 10 ** 6, cell - before),
                          np.where(line_castle[after.clip(max=len(cell) - 1)] & (after < len(cell)), 10 ** 6, after - cell))
    flow = smooth_step((from_end - 0.5) / np.maximum(side, 1)) * line_spills

    # The height the mist is held at on each cell of the lines: a castle holds it at any height, a wall at its
    # own, MIST_CREST over it where mist goes over, more where a fall was placed by hand, and beside a castle
    # it stands MIST_EASE_HEAD higher and comes down to that over the line's MIST_EASE.
    line_held = np.where(line_fall, line_top + flow * (line_level - line_top), line_top + flow * MIST_CREST)
    # What a wall would hold the mist at with nothing going over lower than its top.
    line_plain = np.where(line_fall, np.maximum(line_held, line_top + flow * MIST_CREST), line_held)
    line_held = np.where(line_castle, MIST_TOP, line_held + MIST_EASE_HEAD * (1 - line_ease) * (flow > 0))
    line_held = np.minimum(line_held, MIST_TOP)
    line_plain = np.minimum(np.where(line_castle, MIST_TOP, line_plain), MIST_TOP)
    # No higher on a cell than the mist can stand there by the rise from every other wall's cell (see below):
    # what pours over a wall is what stands at it, not more.
    walls = np.nonzero(line_wall)[0]
    # Behind a mistfall the top is level for MIST_FALL_FLAT blocks, a pool that the fall drains, MIST_FALL_STAND
    # over the height it goes over at save right at the wall, and then rises
    # by MIST_FALL_DRAIN per block until it is where the wall would hold it without the fall. So the fall
    # draws the mist down around itself only: with the gate between the towers at y 80 and the plain rise from
    # there, the mist stood 40 blocks lower against the citadel, 100 blocks away.
    flat = (MIST_FALL_FLAT * flow * line_fall)[walls]
    stand = (np.array(MIST_FALL_STAND, np.float32)[line_of] * flow * line_fall)[walls]
    drain = np.array(MIST_FALL_DRAIN, np.float32)[line_of][walls]
    drains = np.where(line_fall, 0, np.inf)[walls]

    def allowed(away: np.ndarray, standing: bool = True) -> np.ndarray:
        """The height each wall cell (rows) lets the mist's top stand at, `away` blocks from it."""
        plain = line_plain[walls, None] + (MIST_BORDER_RISE + 0.5 * MIST_BORDER_STEEPEN * away) * away
        return np.minimum(plain, line_held[walls, None] + drains[:, None] + standing * stand[:, None] * smooth_step(away / MIST_FALL_STAND_OVER)
                          + drain[:, None] * (away - flat[:, None]).clip(0))

    apart = np.hypot(line_z[walls, None] - line_z[None, walls], line_x[walls, None] - line_x[None, walls])
    line_held[walls] = np.where(line_ends[walls] > 0, line_held[walls], np.minimum(line_held[walls], allowed(apart, False).min(axis=0)))
    # Spilt mist reaches further where it comes over higher, and not equally far everywhere, so that its far
    # edge is not a line drawn beside the wall.
    line_reach = (np.where(line_fan >= 0, line_far, np.where(line_fall, line_far, MIST_SPILL_REACH)
                           * (MIST_SPILL_SHORT + (1 - MIST_SPILL_SHORT) * line_lobe))
                  + np.sqrt(2 * MIST_SPILL_CURVE * (line_held - line_top - MIST_CREST).clip(0)))

    if getattr(args, "debug", False):
        for i in range(len(line_top)):
            if i % 4 == 0:
                print(i, line_x[i] + mask.min_x, line_z[i] + mask.min_z, round(float(line_top[i])), bool(line_castle[i]),
                      round(float(line_ease[i]), 2), bool(near_woods[line_z[i], line_x[i]]), bool(line_spills[i]),
                      round(float(flow[i]), 2), round(float(line_held[i])), round(float(line_reach[i])))
    # Inside the lines the mist's top rises from every wall into the woods, up to MIST_TOP: it is the lowest of
    # what the walls' cells allow, each its own height at the wall and more with every block away: by
    # MIST_BORDER_RISE per block at the wall, so that it is no cliff seen from below, and steeper further in.
    # Where the woods end without a wall it thins out and sinks. At the map's south side it does not end: the
    # shader runs it on past the map, into the wastelands.
    spilling = np.nonzero(flow > 0)[0]
    top = np.full((size_z, size_x), MIST_TOP, np.float32)
    to_wall = np.zeros((size_z, size_x), np.float32)
    wall_of = np.zeros((size_z, size_x), np.int32)
    to_spill = np.zeros((size_z, size_x), np.float32)
    spill_of = np.zeros((size_z, size_x), np.int32)
    for z in range(size_z):
        away = np.hypot(line_z[walls, None] - z, line_x[walls, None] - columns[None])
        top[z] = np.minimum(MIST_TOP, allowed(away).min(axis=0))
        wall_of[z] = walls[away.argmin(axis=0)]
        to_wall[z] = away.min(axis=0)
        away = np.hypot(line_z[spilling, None] - z, line_x[spilling, None] - columns[None])
        spill_of[z] = spilling[away.argmin(axis=0)]
        to_spill[z] = away.min(axis=0)
    held = smooth_step(inside / MIST_BORDER_FADE)
    held = held + (1 - held) * flow[nearest]
    area = np.where(inside > 0, edge * held, 0)
    top = top - MIST_SINK * (1 - edge) ** 2
    top = blur_within(top, inside > 0, MIST_SMOOTH)

    # Past a wall it spills over. The map holds what lies on the ground there: mist as deep as the stretch has
    # it right behind the wall, thinner and thinner, on whatever stands behind the wall, and never higher than
    # it came over at: what stands higher there stands out of it. The fall from the wall's top down to that is
    # not in the map's top: it is as steep as a wall, and the shader works it out from how far past the wall a
    # column is (`gone`, in blocks) and the height the mist came over at (`lip`). `spill` is `gone` as a share
    # of the cell's reach. Each column takes the nearest cell that spills, so that the mist goes round the end
    # of its stretch of wall and its side is no cut.
    reach = line_reach[spill_of]
    past = (inside <= 0) & (to_spill < reach)
    spill = np.where(past, np.clip(to_spill / reach, 0, 1), 0)
    over = line_held[spill_of]
    gone = to_spill.copy()
    lip = over.copy()
    # It lies on the ground without what is one block thick: a fence on a wall raised it there by a block.
    bed_of = box_blur(stout, 3)
    # Nor, past a line that has it so, without what stands on the ground: a house.
    # A hole a column or two wide is not the ground either.
    lowest_near = np.pad(stout, 1, mode="edge")
    for pick in (np.max, np.min):
        lowest_near = np.pad(pick(np.lib.stride_tricks.sliding_window_view(lowest_near, (3, 3)), axis=(-2, -1)), 1, mode="edge")
    lowest_near = lowest_near[1:-1, 1:-1]
    for axis in (0, 1):
        pad = [(0, 0), (0, 0)]
        pad[axis] = (MIST_SPILL_GROUND[0], MIST_SPILL_GROUND[0])
        lowest_near = np.lib.stride_tricks.sliding_window_view(np.pad(lowest_near, pad, mode="edge"), 2 * MIST_SPILL_GROUND[0] + 1, axis=axis).min(axis=-1)
    stands = np.array(MIST_SPILL_STANDS, np.float32)[line_of[spill_of]]
    bed_of = np.where(stands > 0, np.minimum(bed_of, box_blur(lowest_near, MIST_SPILL_GROUND[1]) + stands), bed_of)
    spilt = np.minimum(bed_of + line_deep[spill_of] * (1 - spill), over)
    # No more of it than there is at the wall it comes over.
    thin = (1 - spill) ** 0.5
    share = (flow * np.clip(source, 0, 1))[spill_of]
    # A mistfall spreads as it falls: past the end of its stretch there is none of it at the wall and more
    # with every block from it, so its foot is wider than its lip.
    wide = np.lib.stride_tricks.sliding_window_view(np.pad(flow * line_fall * np.clip(source, 0, 1), MIST_FALL_WIDEN[0], mode="edge"),
                                                    2 * MIST_FALL_WIDEN[0] + 1).max(axis=1)
    wide = box_blur(wide[None], MIST_FALL_WIDEN[0] // 2)[0]
    narrow = share
    share = np.maximum(share, wide[nearest] * smooth_step(to_spill / MIST_FALL_WIDEN[1]))
    # A fall that fans out: as wide as its stretch of line for the first blocks past it, between whatever
    # stands on either side, then wider with every block, and shorter at its sides than in its middle, so
    # that its end is round. Thinner towards its sides all the way.
    zz, xx = np.mgrid[0:size_z, 0:size_x]
    for number, (_, _, _, _, _, _, straight, spread, _, _) in enumerate(MIST_FALLS):
        cells = np.nonzero(line_fan == number)[0]
        if not len(cells):
            continue
        first, last, centre = cells[0], cells[-1], cells[len(cells) // 2]
        along_line = np.array((line_z[last] - line_z[first], line_x[last] - line_x[first]), np.float32)
        half = 0.5 * (np.hypot(*along_line) + 1)
        along_line /= max(np.hypot(*along_line), 1e-4)
        out_of = np.array((-along_line[1], along_line[0]))
        middle_z, middle_x = 0.5 * (line_z[first] + line_z[last]), 0.5 * (line_x[first] + line_x[last])
        if inside[int(round(middle_z + 6 * out_of[0])), int(round(middle_x + 6 * out_of[1]))] > 0:
            out_of = -out_of
        along_fan = (zz - middle_z) * out_of[0] + (xx - middle_x) * out_of[1]
        aside = np.abs((zz - middle_z) * along_line[0] + (xx - middle_x) * along_line[1])
        aside = aside / (half + spread * (along_fan - straight).clip(0))
        far = line_reach[centre] * (1 - MIST_FAN_ROUND * aside.clip(0, 1) ** 2)
        within = (inside <= 0) & (along_fan > 0) & (aside < 1) & (along_fan < far)
        fan_spill = np.where(within, np.clip(along_fan / far, 0, 1), 0)
        fan_thin = (1 - fan_spill) ** 0.5 * smooth_step((1 - aside) / MIST_FAN_SIDE)
        fan_share = np.clip(source[centre], 0, 1)
        # Its own columns, and those of a spill beside it where the fan has more mist than that spill: so
        # neither ends in a cut where they meet.
        mine = (inside <= 0) & (np.isin(spill_of, cells) | (within & (fan_thin * fan_share > np.where(past, thin * share, 0))))
        here = mine & within
        past = np.where(mine, here, past)
        spill = np.where(mine, fan_spill, spill)
        over_here = line_held[centre]
        fan_top = np.minimum(bed_of + line_deep[centre] * (1 - spill), over_here)
        spilt = np.where(mine, fan_top, spilt)
        gone = np.where(mine, along_fan.clip(0), gone)
        lip = np.where(mine, over_here, lip)
        thin = np.where(mine, fan_thin, thin)
        share = np.where(mine, fan_share, share)
        narrow = np.where(mine, fan_share, narrow)
    top = np.where(inside > 0, top, np.where(past, blur_within(spilt, past, 2), top))
    area = np.where(past, thin, area)
    # A stretch of wall that spills ends at one that does not; the mist's edge there is not a cut.
    area = np.where(inside <= 0, box_blur(box_blur(area, 3), 3) * past * share, area)

    top = np.clip(top, 0, MIST_TOP)
    area = np.clip(area, 0, 1)
    # Green: inside, how near a wall is, up to MIST_CALM_SHARE at the wall; past the wall, on top of that, how
    # many blocks past it the column is, full at MIST_SPILL_FAR. One value that runs on across the wall, so the texture's filtering does not mix two meanings.
    # Not where the mist is held higher than the wall beside a castle: there it would be a ramp drawn with a ruler.
    calm = np.where(inside > 0, np.clip(1 - to_wall / MIST_CALM, 0, 1) * line_ease[wall_of], 0)
    # The blocks past the wall run on for MIST_SPILL_RIM blocks outside the spilt mist's outline. With 0 there,
    # the texture's filtering took the count down to 0 across the outline's last block, and where it passed the
    # few blocks at which a fall's face is still at the wall's top the shader stood a sliver of fall, a tenth of
    # a block thick and as high as the wall: a thin shaft of mist along the far edge of what lies on the ground,
    # 25 blocks from the wall (the maintainer on the live server, 2026-12-03).
    counted = past | ((inside <= 0) & (distance_to(past, MIST_SPILL_RIM + 1) <= MIST_SPILL_RIM))
    green = np.where(counted, MIST_CALM_SHARE + (1 - MIST_CALM_SHARE) * np.clip(gone / MIST_SPILL_FAR, 0, 1), MIST_CALM_SHARE * calm)

    # Mistpools: from every column of spilt mist a pool spreads over the ground, losing a share of itself with
    # every block it goes, less from the foot of a mistfall, and a larger share with every block the ground
    # rises: it runs down a slope freely, round a house and not onto its roof. `floor` is the top of each
    # column's highest block that is not a leaf, which is the ground wherever the pool can be seen from above,
    # less what stands on the ground: the mask holds every block that is drawn, and around Highlands Gate a
    # third of the columns end in grass or a flower, one or two blocks over the ground. A column that stands
    # that much over the lower third of the 25 around it is taken for one of those. With the plant as the
    # ground, the pool stood a block higher on every such column, as a box of mist around each plant (live
    # server, 2026-12-02). A lone block on the ground is taken for a plant too, and then stands out of the
    # pool, and the upper edge of a step in the ground moves in by a block.
    around = np.lib.stride_tricks.sliding_window_view(np.pad(wood_top, MIST_POOL_PLANT[0], mode="edge"),
                                                      (2 * MIST_POOL_PLANT[0] + 1,) * 2).reshape(size_z, size_x, -1)
    under = np.partition(around, MIST_POOL_PLANT[1], axis=-1)[..., MIST_POOL_PLANT[1]]
    plant = (wood_top > under) & (wood_top <= under + MIST_POOL_PLANT[2])
    floor = np.where(plant, under, wood_top).astype(np.float32) + 1
    falls = line_fall
    lowest = floor
    for axis in (0, 1):
        pad = [(0, 0), (0, 0)]
        pad[axis] = (MIST_POOL_LOW[0], MIST_POOL_LOW[0])
        lowest = np.lib.stride_tricks.sliding_window_view(np.pad(lowest, pad, mode="edge"), 2 * MIST_POOL_LOW[0] + 1, axis=axis).min(axis=-1)
    low = floor <= lowest + MIST_POOL_LOW[1]
    # Not from what a fall has spread to past the ends of its stretch: the pools are as they were before it did.
    feeds = (inside <= 0) & past & (area * narrow / np.maximum(share, 1e-4) > MIST_POOL_SOURCE) & low
    # Each pool keeps the pace of the spill it came from.
    pace = np.where(falls[spill_of], 1 / MIST_POOL_FALL, 1 / MIST_POOL_REACH).astype(np.float32)
    pool = np.where(feeds, np.array(MIST_POOL_LINE, np.float32)[line_of[spill_of]], 0).astype(np.float32)
    # Where the woods end without a wall, in the boxes placed by hand, the mist feeds a pool wherever it stands
    # on the ground, and the pool may lie inside the lines.
    climb = np.full((size_z, size_x), MIST_POOL_CLIMB, np.float32)
    seeps = np.zeros((size_z, size_x), bool)
    for x0, z0, x1, z1, much, reach, rise in MIST_POOL_SEEPS:
        box = ((zs >= z0) & (zs <= z1))[:, None] & ((xs >= x0) & (xs <= x1))[None]
        seeps |= box
        pace = np.where(box, 1 / reach, pace).astype(np.float32)
        climb = np.where(box, rise, climb).astype(np.float32)
        pool = np.where(box & (inside > 0) & (area > MIST_POOL_SOURCE) & (top > floor + MIST_POOL_SEEP_OVER) & low,
                        np.maximum(pool, much), pool).astype(np.float32)
    for _ in range(4 * MIST_POOL_FALL):
        padded, floors = np.pad(pool, 1, mode="edge"), np.pad(floor, 1, mode="edge")
        best = pool
        for dz in (-1, 0, 1):
            for dx in (-1, 0, 1):
                if dz or dx:
                    window = (slice(1 + dz, 1 + dz + size_z), slice(1 + dx, 1 + dx + size_x))
                    best = np.maximum(best, padded[window] - pace * (1.414 if dz and dx else 1)
                                      - climb * (floor - floors[window]).clip(0))
        best = np.where((inside > 0) & ~seeps, 0, best)
        if np.array_equal(best, pool):
            break
        pool = best
    pool = box_blur(np.clip(pool, 0, 1) * low, 1) * ((inside <= 0) | seeps) * (floor >= MIST_POOL_FLOOR) * low
    # Not under the mist it came from, where that hides the ground.
    under = area * smooth_step((top - floor - MIST_POOL_SEEP_UNDER[0]) / (MIST_POOL_SEEP_UNDER[1] - MIST_POOL_SEEP_UNDER[0]))
    pool = np.where(seeps & (inside > 0), (pool * (1 - under)).astype(pool.dtype), pool)

    # Two tiles, one over the other: the mist, and under it the pools.
    out = np.zeros((2 * size_z, size_x, 4), np.uint8)
    out[:size_z, :, 0] = np.round(top)
    out[:size_z, :, 1] = np.round(green * 255)
    out[:size_z, :, 3] = np.round(area * 255)
    # For a ray on its way through clear air: how far it can go before it may meet mist. Rounded down.
    out[:size_z, :, 2] = np.floor(2 * distance_to(out[:size_z, :, 3] > 0, MIST_CLEAR))
    # In spilt mist and within MIST_TOP_NEAR blocks of a wall, where that is 0, the top is in whole blocks and
    # the blue holds the rest of it: the two add up, so the texture's filtering holds for the sum. In whole
    # blocks alone a sloping top was a flight of steps, each a level stretch and a ramp one block long: lines
    # like a map's contours on spilt mist, whose surface is a skin, and on the calm mist behind a wall, which
    # has next to no billows (live server, 2026-12-03). Not deeper in the woods, where the billows are 15
    # blocks high and the rest would be most of the file. Not where there is next to no mist: the shader reads
    # the blue of a column's own texel as the way to the mist wherever the filtered outline is under 1/255,
    # and with MIST_TOP_REST of 255 here that cannot be such a texel.
    exact = (past | ((inside > 0) & (to_wall < MIST_TOP_NEAR))) & (out[:size_z, :, 3] >= MIST_TOP_REST)
    out[:size_z, :, 0] = np.where(exact, np.floor(top), out[:size_z, :, 0])
    out[:size_z, :, 2] = np.where(exact, np.round((top - np.floor(top)) * 255), out[:size_z, :, 2])
    # What a pool lies on is not each column's own ground but the ground evened out, among the low columns
    # only: mist lies level, over a step in the ground as a slope and not as a step of its own, and what stands
    # on the ground stands in it. With each column's own ground the pool had an edge at every block (live
    # server, 2026-12-02). In whole blocks and, in blue, the rest: the two add up, so the texture's filtering
    # holds for the sum. Only where a pool is or is beside: elsewhere it would be most of the file.
    bed = np.clip(blur_within(floor, low, MIST_POOL_EVEN), MIST_POOL_FLOOR, 255)
    bed = np.where(box_blur(pool > 0, 1) > 0, bed, 0)
    out[size_z:, :, 0] = np.floor(bed)
    out[size_z:, :, 1] = np.round(pool * 255)
    out[size_z:, :, 2] = np.round((bed - np.floor(bed)) * 255)
    # The height the mist came over the wall at, for the column's nearest stretch that spills: with the blocks
    # past the wall, in the first tile's green, what the shader shapes a fall from. On every column, so that
    # the texture's filtering has the same thing on both sides of a spill's outline.
    out[size_z:, :, 3] = np.round(np.clip(lip, 0, 255))
    path = Path(args.out)
    path.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(out, "RGBA").save(path, optimize=True)
    there = area > 0.5
    print(f"wrote {path}: {size_x} x {size_z}, {path.stat().st_size:,} bytes")
    print(f"origin x {mask.min_x}, z {mask.min_z}; woods {100 * woods_within.mean():.1f}% of columns, "
          f"mist over {100 * (area > 0).mean():.1f}%, spilt over {100 * past.mean():.1f}%, pools over "
          f"{100 * (pool > 0.02).mean():.1f}%; its top "
          f"{np.percentile(top[there & ~past], [1, 25, 50, 99]).round(0)} in the woods, "
          f"{int(line_spills.sum())} of {len(line_top)} blocks of border spill, their wall "
          f"{np.percentile(line_top[line_spills], [5, 50, 95]).round(0)} high, the mist over it by up to "
          f"{(line_held - line_top)[line_spills].max():.0f}")
    if args.preview:
        preview = Path(args.preview)
        preview.mkdir(parents=True, exist_ok=True)
        shade = np.clip(wood_top / 255, 0, 1) * 110
        picture = np.repeat(shade[..., None], 3, axis=-1)
        level = np.clip((top - 60) / (MIST_TOP - 60), 0, 1)
        tint = np.stack((60 + 195 * level, 110 + 145 * level, 255 * np.ones_like(level)), axis=-1)
        covers = (area * (top > wood_top))[..., None]
        picture = picture * (1 - covers) + tint * covers
        orange = (area * (top > wood_top) * past)[..., None]
        picture = picture * (1 - orange) + np.array((255, 120, 60)) * orange
        green_pool = (pool * (1 - orange[..., 0]) * 0.8)[..., None]
        picture = np.round(picture * (1 - green_pool) + np.array((90, 255, 120)) * green_pool).astype(np.uint8)
        picture[line_z, line_x] = np.where(line_spills[:, None], (255, 0, 255), (255, 255, 0))
        Image.fromarray(picture).save(preview / "mistwoods_map.png")
        print(f"wrote {preview / 'mistwoods_map.png'}: the mist where it stands above what is there, lighter where "
              f"it is higher; spilt mist orange; pools green; the borders magenta where mist spills, yellow where not")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mask", type=Path)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("info").set_defaults(run=cmd_info)
    p = sub.add_parser("preview")
    p.add_argument("--out", default="build/mask-preview")
    p.add_argument("--name", default="mask")
    p.set_defaults(run=cmd_preview)
    p = sub.add_parser("reduce")
    p.add_argument("--out", required=True, help="PNG to write, under src/main/resources/assets/wynnvista/textures/effects/")
    p.set_defaults(run=cmd_reduce)
    p = sub.add_parser("reduce-mistwoods")
    p.add_argument("--out", required=True, help="PNG to write, under src/main/resources/assets/wynnvista/textures/effects/")
    p.add_argument("--preview", help="folder for a picture of what the map holds")
    p.add_argument("--debug", action="store_true", help="print what was found along the two borders")
    p.set_defaults(run=cmd_reduce_mistwoods)
    args = parser.parse_args()
    args.run(Mask(args.mask), args)


if __name__ == "__main__":
    main()
