#version 330 core

// The mist of the Mistwoods, seen from outside the woods and from above them: a body of mist that fills the
// basin up into the crowns of the giant trees, with a top of rolling billows. It is a ray-marched layer between
// the ground and a top whose height comes from the area's map: highest over the middle of the woods, held
// against the citadel's wall and the mountains, coming down to the height of the low walls at the rim, where
// it goes over them. The billows are noise that moves the top, lit by the sun through the mist, so the hollows
// between them are in shade.
//
// Where it goes over a wall it is a mistfall: level over the wall's top, then a sheet that plunges down the
// wall's far side in strands, falling faster the further it has fallen, with a bank of mist rolling at its
// foot and running on over the ground.
//
// Past the borders, around where mist has come over a wall, mistpools lie on the ground: mist under a block
// deep. The march cannot draw that: it is shaded on the terrain the pixel shows, as height fog over the ground
// the map's second tile holds.
//
// Inside the woods the game fogs the view itself, with the biome's fog; as that comes on, this goes out.

#include "scene.glsl"

uniform sampler2D uTerrainMap;  // two tiles, the second under the first. First: r: height of the mist's top, past a wall of what lies on the ground there, in whole blocks where b has the rest, g: up to CALM_SHARE how near a wall is, above it how many blocks past the wall spilt mist is, full at FALL_FAR, b: outside the mist, how far off it is, in half blocks, in it the rest of the top's height near a wall and past it, a: the mist's outline. Second: r: height of the ground a mistpool lies on, evened out, in whole blocks, b: the rest of it, g: how much of a pool lies on it, a: the height mist came over the nearest wall at
uniform vec4 uMap;              // xy: the map's corner, camera-relative, zw: the size of one tile in blocks
uniform float uCameraY;
uniform vec2 uNoiseOrigin;      // the camera's place within one repeat of the noise pattern, in blocks
uniform float uPhase;           // 0..1 over the time after which the moving patterns repeat
uniform vec3 uLightDir;         // unit direction towards the sun or moon
uniform vec3 uLightColor;
uniform vec3 uAmbient;
uniform float uGlow;            // 1 at night, less by day
uniform float uInBiomeFog;      // how far the camera is in the fog the Mistwoods' biome lays over the screen, 0..1

layout(location = 0) out vec4 fragColor;       // premultiplied colour and opacity
layout(location = 1) out float fragDistance;   // terrain distance, for the half-resolution path

const float TOP = 165.0;                // the map's highest top
const float FLOOR = 28.0;               // below the lowest ground of the woods and of Timasca behind the wall, where mistpools lie
const float RISE = 24.0;                // the most the billows stand above the map's top
const float SWELL = 8.0;                // blocks the top heaves up and down by, in swells of some 128 blocks
const float BILLOW = 15.0;              // blocks the billows stand out of it, 30 to 60 blocks across
const float PUFF = 5.0;                 // and the puffs on them, some 15 blocks across
const float WISP = 3.5;                 // blocks the fine noise frays the surface by
const float SOFT = 10.0;                // blocks below the surface over which the mist reaches its full density
const float FUZZ = 10.0;                // blocks above the surface at which its haze begins
const float CALM_SHARE = 0.25;          // of the map's green: up to it, how near a wall is; the rest, how far past it
const float SPILL_BILLOW = 0.3;         // share of the billows left in mist at a wall
const float SPILL_DENSE = 3.0;          // times the body's density that spilt mist has
const float FALL_DENSE = 7.0;           // and where it is falling: a sheet that lies against a wall's face is 3 to 5 blocks thick
const float LIP_DENSE = 4.0;            // and on the wall it goes over, where it lies as a thin pool before it falls
const float LIP_DEEP = 7.0;             // blocks below the lip at which it has its full density
// A mistfall: mist that has gone over a wall. It crosses the wall's top level, plunges down its far side as a
// sheet and runs on over the ground behind.
const float FALL_FAR = 96.0;            // blocks past a wall at which the map's green is full
const float LIP = 7.0;                  // blocks past the border's line over which the mist stays level: the wall's top from the line to its far edge (see MIST_WEST in mask_tool.py)
const float PLUNGE = 2.0;               // blocks further at which its face drops by a block per block; steeper after
const float FALL_SKIN = 3.0;            // times as sharp as the body's the surface of spilt mist is: a sheet a few blocks thick has a skin
const float FALL_OUT = 2.0;             // blocks a second the mist moves away from the wall
const float FALL_FAST = 9.0;            // blocks a second it falls at in the end
const float FALL_SLOW = 4.4;            // seconds it is behind a fall at that speed all the way: it goes over the lip at 1.5 blocks a second
const float FALL_EASE = 8.0;            // blocks of fall over which it gathers that speed
const float STRAND = 4.0;               // blocks to a cell of the noise a fall's strands are made of, across the way it runs; PERIOD is a whole number of 32 of them
const float STRAND_VEIL = 0.55;         // share of the mist that is missing between the strands
const float STRAND_CUT = 1.6;           // blocks the surface is lower by between them
const float FALL_BULGE = 5.5;           // blocks the falling sheet bulges out and in by, once it has fallen
const float FALL_RAGGED = 22.0;         // this many blocks
const float FALL_CALM = 0.6;            // and at the lip, where it is smooth
const float FALL_LEAN = 0.5;            // of that by which it stands out as a whole: against a wall's face the sheet is 3 to 5 blocks thick, and a lump that goes in as far as it goes out leaves a hole
const float FALL_NEAR = 36.0;           // blocks from the camera at which falling mist is whole: a fall is seen from its foot
const float LIP_NEAR = 30.0;            // and the pool on the wall, for a camera in it; for one above it nothing of it is thinned: it is too thin to hide much
const float LIP_ABOVE = 5.0;            // blocks over the pool from which a camera is above it
const float FALL_FRAY = 3.5;            // blocks the fine noise frays the face of a fall by once it is spray, 1.2 at the lip: it tumbles
// Spray: the further a fall has come down, the more it spreads and blows away. Its surface loses its skin,
// it thins, its lumps stand further out, and it is wider along the wall.
const float SPRAY_FROM = 5.0;           // blocks below the lip at which that begins
const float SPRAY_FULL = 36.0;          // and at which it is all spray
const float SPRAY_SKIN = 1.6;           // times as sharp as the body's its surface is then: haze from 6 blocks outside it
const float SPRAY_THIN = 0.8;           // share of its density left
const float SPRAY_OUT = 0.2;            // of a lump's size by which the lumps stand out more than in
const float SPRAY_EDGE = 0.07;          // share of the map's outline at which it is whole, where the rest needs 0.3
const float POOL_FLAT = 0.85;           // share of the billows taken out of the mist that stands level behind a fall
const float FOOT = 4.0;                 // blocks past where a fall's face comes down to what lies on the ground from which the mist under it is lying mist
const float SPLASH = 0.2;               // blocks the mist stands up by at the foot of a fall, per block it fell
const float SPLASH_MOST = 40.0;         // blocks of fall that count for that
const float SPLASH_REACH = 10.0;        // blocks from the foot at which it is down to 1/e
const float EXTINCTION = 0.075;         // per block of full mist
const float SHADE = 0.032;              // the same for the sun's light on its way through the mist
const float AMBIENT_DEPTH = 20.0;       // blocks below the top at which the sky's light is down to 1/e
const float NEAR_CLEAR = 0.1;           // share of the mist left right at the camera, so a player inside can see
const float NEAR_RANGE = 80.0;          // blocks over which it returns to full
const float FAR = 1300.0;               // blocks of ray marched at most
const float MAX_OPACITY = 0.98;
const int MAX_STEPS = 72;
const float SKIRT = 56.0;               // blocks past the map's south side over which the mist runs on and thins out
const float DEEP = 40.0;                // blocks below the map's top from which the mist is whole whatever its billows do: they and the fraying lower the surface by 22 at most, and it is whole SOFT below that

const float PERIOD = 2048.0;            // blocks per repeat of the noise; one of its cells is 64 blocks at scale 1
const vec2 WIND = vec2(-3.0, 1.0);      // noise repeats the mist drifts per uPhase: 1 block a second, down the valley
const float CHURN = 12.0;               // noise repeats the billows turn over through per uPhase; a whole number
const float TUMBLE = 300.0;             // noise repeats that fraying falls through per uPhase: 6 blocks a second; a whole number
const float RUN = 100.0;                // noise repeats a fall's strands run through per uPhase, which is 6400 seconds: one in 64 seconds, a cell in 2; a whole number

const float POOL_DEEP = 0.9;            // blocks a mistpool is deep
const float POOL_EXTINCTION = 0.7;      // per block of it at the ground: thin seen from above, a veil seen along the ground
const float POOL_MOST = 0.7;            // the most of the ground it hides
const float POOL_BACK = 12.0;           // blocks of the ray before the terrain over which it is looked for
const int POOL_SAMPLES = 8;             // at this many points
const float POOL_UNDER = 2.5;           // blocks under a pool's surface below which there is none of it: 1.6 under the ground it lies on
const float POOL_FAR = 260.0;           // blocks from the camera at which it begins to go out: it is a thing seen from near
const float POOL_DRIFT = 8.0;           // noise repeats its wisps change through per uPhase; a whole number

const vec3 MIST = vec3(0.89, 0.94, 0.90);           // pale sage, the colour the woods' own fog has in daylight, a little greyer
const float FOG_FLOOR = 0.12;           // the least brightness WynnIris gives the biome's fog
const vec3 NIGHT_LIGHT = vec3(0.045, 0.06, 0.05);   // light of its own the mist keeps at night, times uGlow
const float SKY_TINT = 0.5;             // share of the sky light's hue the mist takes on; it is white water
const float SUN_SHARE_MIST = 1.0;       // of the sun or moon light that reaches the mist's lit side
const float FORWARD_MOST = 1.5;         // the most the light seen towards the sun is raised by
const float SKY_DEEP = 0.4;             // share of the sky's light left deep in the mist
const float SKY_TOP = 0.8;              // and at its top: the sun, not the sky, shapes the billows
const float SKY_ABOVE = 0.3;            // sine of the elevation of the sky the mist is lit by
// Under a pack that keeps a light card (Wynn-Photon) the mist is lit by the pack's own light, not by the look
// of its sky: these are the shares of that light a white surface would get that the mist gets.
const float CARD_SUN = 1.3;             // of the sun's or moon's, where nothing shades it and seen across the light
const float CARD_SKY = 0.7;             // of the sky's, at the top of the mist
const float CARD_HOLLOW = 0.4;          // share of the sky's light left where the sun's does not reach: when the sun is low the pack's light is nearly all sky, and without this the billows have no shape
const float CARD_TINT = 0.5;            // share of that light's hue the mist takes on: it is white water, and with all of it the mist is the colour of the pack's haze and is lost in it
// The lit mist is rolled off towards a white below 1, so the sunlit tops keep their shape instead of clipping.
const float KNEE = 0.65;                // brightness up to which the light is left as it is
const float WHITE = 0.95;               // the brightness it rolls off towards

/**
 * The map at `at`, in blocks from its corner; in `past` how far outside the map that is. Only on the map's
 * south side is there mist, which runs on from there into the wastelands.
 */
vec4 mistMap(vec2 at, out float past) {
    vec2 inside = clamp(at, vec2(0.5), uMap.zw - 0.5);
    past = length(at - inside);
    return textureLod(uTerrainMap, inside / vec2(uMap.z, 2.0 * uMap.w), 0.0);
}

/** Noise that is 0 along creases and rises to rounded tops between them: the shape of a cloud's billows. */
float billow(vec3 p) {
    float n = 2.0 * noise(p) - 1.0;
    // A crease as sharp as the noise makes it is a line drawn on the mist.
    return sqrt(n * n + 0.03);
}

/**
 * Set by mist(): blocks by which the march must take the surface to be nearer than the depth mist() returns
 * says. The depth of spilt mist is sharpened, and is then no distance in blocks.
 */
float slack = 0.0;

/** Set by mist(): blocks from the camera at which the mist at p is no longer thinned for a viewer inside it. */
float clearRange = 0.0;

/** The height mist came over the wall at that is nearest to `at`, in blocks from the map's corner. */
float lipAt(vec2 at) {
    vec2 inside = clamp(at, vec2(0.5), uMap.zw - 0.5);
    return textureLod(uTerrainMap, vec2(inside.x, inside.y + uMap.w) / vec2(uMap.z, 2.0 * uMap.w), 0.0).a * 255.0;
}

/**
 * The mist at p, camera-relative: x how much of it there is, 1 in the body, less where the area thins it out
 * and more in spilt mist, y how far below its top p is, in blocks, negative outside the mist's outline, z how
 * far below (positive) or above (negative) its surface, which is the top with the billows on it and past a
 * wall the face of a fall. `detail` is how much of the shape is worked out: 0 the billows and a fall's smooth
 * shape only, 1 the puffs on them and a fall's strands and lumps, 2 and more the fine fraying.
 */
vec3 mist(vec3 p, int detail) {
    slack = 0.0;
    clearRange = NEAR_RANGE;
    float outside;
    vec2 at = p.xz - uMap.xy;
    vec4 map = mistMap(at, outside);
    float area = map.a * (1.0 - smoothstep(0.0, SKIRT, outside));
    float y = uCameraY + p.y;
    float thin = smoothstep(0.0, 0.3, area);
    // Outside the mist's outline its side may be near, as high as the wall it ends at, and the height of its
    // top tells nothing. The map tells how far off it is, less what the map's rounding and filtering may be
    // out by; the march's step in clear air is at most 1.4 times what is returned above FUZZ. Read from the
    // one texel `at` is in: filtered, it would be mixed with what the blue holds inside the mist.
    if (area <= 0.004) {
        ivec2 texel = ivec2(clamp(at, vec2(0.5), uMap.zw - 0.5));
        return vec3(0.0, -1.0, -FUZZ - max(0.9 * texelFetch(uTerrainMap, texel, 0).b * 127.5 - 2.0, 0.0) / 1.4);
    }
    // The top in whole blocks and, in blue, the rest of it where the map has it: the two add up, so the
    // filtering holds for the sum. In whole blocks alone, until 2026-12-03, a top that sloped was a flight
    // of steps a block high, each a level stretch and a ramp one block long, and where the surface is
    // smooth, on spilt mist and on the calm mist behind a wall, every step was a line on it, like the
    // contours of a map.
    float top = map.r * 255.0 + map.b;
    // At a wall the mist lies calm, so that it does not stand over the wall in billows as a cliff; past the
    // wall it has spilt over it, `gone` blocks ago.
    float calm = smoothstep(0.0, CALM_SHARE, map.g);
    float gone = FALL_FAR * clamp((map.g - CALM_SHARE) / (1.0 - CALM_SHARE), 0.0, 1.0);
    float spilt = smoothstep(0.0, LIP, gone);
    // The fall: over the wall's top the mist is level, at the height it came over at, and past the wall's far
    // side its face drops away, steeper with every block, down to what lies on the ground there, which is
    // what the map's top holds past a wall. `steep` is that face's slope.
    float lying = top;
    float lip = top;
    float face = top;
    float steep = 0.0;
    if (gone > 0.0) {
        lip = lipAt(at);
        float beyond = max(gone - LIP, 0.0);
        face = lip - beyond * beyond / (2.0 * PLUNGE);
        steep = beyond / PLUNGE;
        top = max(lying, face);
    }
    // Nothing of it reaches this high here: no noise needs reading. The surface is about as far below as the
    // top is.
    if (y > top + RISE) return vec3(thin, 0.0, top - y);
    // Far under the top, away from the walls, the mist is whole whatever the billows do, and no noise needs
    // reading either: the depth returned is no more than the true one and no less than SOFT.
    if (map.g <= 0.0 && top - y > DEEP) return vec3(thin, top - y, top - y - (DEEP - SOFT));

    // The pattern drifts with the wind and turns over slowly as it goes.
    vec2 place = (uNoiseOrigin + p.xz) / PERIOD - WIND * uPhase;
    float lift = y / PERIOD - CHURN * uPhase / 8.0;
    // The billows as a whole are damped, about the level they stand on: damping the noise alone, as was done
    // for spilt mist until 2026-12-01, lowered the surface by 5 to 12 blocks, under the top of the wall. They
    // go onto a wall with the mist and are gone where it plunges.
    float billows = 0.0;
    if (spilt < 1.0) {
        float swell = noise(vec3(place, 0.31));
        float big = billow(vec3(place * 2.0, lift * 2.0 + 0.5));
        float mid = billow(vec3(place * 4.0 + 0.37, lift * 4.0));
        float shape = 0.65 * big + 0.35 * mid;
        billows = SWELL * (2.0 * swell - 1.0) * (1.0 - calm) + BILLOW * (2.0 * shape - 0.9) * mix(1.0, SPILL_BILLOW, calm);
        if (detail >= 1) billows += PUFF * (2.0 * billow(vec3(place * 8.0 + 0.11, lift * 8.0)) - 0.8) * mix(1.0, 0.5, calm);
        billows *= 1.0 - spilt;
    }
    // Behind a wall it goes over the mist stands level, as a pool the fall drains: where its top is at the
    // height it goes over at, within some 24 blocks of the wall, it has next to no billows.
    float pooled = 0.0;
    if (map.g > 0.0 && spilt < 1.0) {
        if (gone <= 0.0) lip = lipAt(at);
        pooled = smoothstep(0.0, 0.2 * CALM_SHARE, map.g) * (1.0 - smoothstep(3.0, 12.0, lying - lip));
        billows *= 1.0 - POOL_FLAT * pooled;
    }
    float under = top + billows - y;
    float fell = 0.0;
    float spray = 0.0;
    if (gone > 0.0) {
        // Past the wall the depth is a distance from the surface and not a height under it: the face of a
        // fall is as steep as a wall, and a height under it tells nothing of how near it is. The mist is
        // what is inside the face or under what lies on the ground.
        float falling = (face - y) / sqrt(1.0 + steep * steep);
        float drop = max(lip - y, 0.0);
        float between = 0.0;
        float lump = 0.5;
        float ragged = 0.0;
        if (detail >= 1) {
            // It runs: every pattern on it is carried along by the mist, out from the wall at FALL_OUT, down
            // at a speed that grows from that of the lip to FALL_FAST, and on over the ground. `age` is the
            // seconds since the mist that is at p went over the lip; a pattern laid out over the age and the
            // way along the wall, read at the age less the time, moves as the mist does, and its strands are
            // short at the lip and drawn out long where it falls fast.
            float age = gone / FALL_OUT + drop / FALL_FAST + FALL_SLOW * (1.0 - exp(-drop / FALL_EASE));
            float when = age / 64.0 - RUN * uPhase;
            // Which way it runs is the way the map's green rises; along the wall is across that. One pattern
            // for a wall that runs along z and one for a wall along x, each by its share.
            float unused;
            vec2 runs = vec2(mistMap(at + vec2(3.0, 0.0), unused).g, mistMap(at + vec2(0.0, 3.0), unused).g) - map.g;
            vec2 share = runs * runs / max(dot(runs, runs), 1.0e-8);
            vec2 across = (uNoiseOrigin + p.xz) / (32.0 * STRAND);
            float strands = share.x * (0.65 * noise(vec3(0.41, across.y, when)) + 0.35 * noise(vec3(0.77, across.y * 2.0, when * 2.0)))
                    + share.y * (0.65 * noise(vec3(across.x, 0.83, when)) + 0.35 * noise(vec3(across.x * 2.0, 0.29, when * 2.0)));
            between = 1.0 - smoothstep(0.34, 0.52, strands);
            // Smooth where it goes over the lip, ragged once it has fallen: it bulges out and in, in lumps
            // that fall with it, and rolls on over the ground.
            ragged = smoothstep(0.0, FALL_RAGGED, drop);
            float deep = 0.5 * gone / (32.0 * STRAND);
            // Plain noise, with no creases: until 2026-12-03 the smaller lumps were billows, whose creases
            // are softened for billows 30 blocks across and not for lumps of 4. On a sheet with a skin a
            // crease is a groove a fraction of a block wide. Taken for the cause of the thin rings and wavy
            // lines the maintainer saw on the face of a fall on the live server, in direct sunlight, which
            // move with the mist; the fixture did not show them, so this is not confirmed there.
            lump = share.x * (0.6 * noise(vec3(deep, 0.5 * across.y, when * 0.5 + 0.37)) + 0.4 * noise(vec3(2.0 * deep, across.y, when + 0.19)))
                    + share.y * (0.6 * noise(vec3(0.5 * across.x, deep, when * 0.5 + 0.61)) + 0.4 * noise(vec3(across.x, 2.0 * deep, when + 0.53)));
        }
        // At the foot of a fall the mist piles up and rolls: what lies on the ground stands higher there, by
        // more the further it fell, in the lumps that came down with it.
        float foot = max(lying - face, 0.0) / max(steep, 0.5);
        float splash = SPLASH * clamp(lip - lying, 0.0, SPLASH_MOST) * exp(-foot / SPLASH_REACH);
        float bank = lying + splash * (0.4 + 1.2 * lump) - y;
        top = max(top, lying + splash);
        float sheet = max(bank, falling);
        // What is under the face of a fall is falling, down to the foot: the map lays mist on whatever is
        // behind the line, which at a wall with a sloping face is the face, and as lying mist, with less
        // than half the density, the fall on such a wall could be seen through from in front.
        float inFall = max(smoothstep(-2.0, 2.0, falling - bank), 1.0 - smoothstep(0.0, FOOT, foot));
        fell = spilt * inFall;
        spray = inFall * smoothstep(SPRAY_FROM, SPRAY_FULL, drop);
        sheet += mix(FALL_CALM, FALL_BULGE, ragged) * (2.0 * lump - 1.0 + FALL_LEAN + SPRAY_OUT * spray) - STRAND_CUT * between * mix(0.4, 1.0, ragged);
        // As spray it is wider along the wall: the map thins a fall out towards the ends of its stretch.
        thin = smoothstep(0.0, mix(0.3, SPRAY_EDGE, spray), area) * (1.0 - STRAND_VEIL * spilt * between);
        // Spilt mist is a few blocks deep where the body is a hundred: with the body's density and its soft
        // edge it could not be seen at all. On the wall, before it falls, it is thin.
        float dense = mix(SPILL_DENSE, FALL_DENSE * mix(1.0, SPRAY_THIN, spray), inFall);
        thin *= mix(1.0, mix(LIP_DENSE, dense, smoothstep(0.0, LIP_DEEP, drop)), spilt);
        float sharp = mix(1.0, mix(FALL_SKIN, SPRAY_SKIN, spray), spilt);
        under = mix(under, sheet * sharp, spilt);
        // The march's step is 0.7 of the depth over the ray's climb, which is at least a half: for a depth
        // that is a distance, and a sharpened one, that is as much too long.
        slack = max(-under - FUZZ, 0.0) * (1.0 - 0.5 / sharp) * spilt;
        float onWall = smoothstep(0.0, 1.5, gone) * (1.0 - smoothstep(LIP, LIP + 4.0, gone));
        clearRange = mix(mix(NEAR_RANGE, FALL_NEAR, fell), mix(LIP_NEAR, 2.5, smoothstep(1.0, LIP_ABOVE, uCameraY - lip)), onWall);
    }
    // In blocks on a fall, whose depth is sharpened; a share of the body's on the pool behind one.
    float fray = mix(WISP * (1.0 - 0.6 * pooled), mix(1.2, FALL_FRAY, spray) * mix(FALL_SKIN, SPRAY_SKIN, spray), fell);
    if (detail >= 2 && under > -FUZZ - fray && under < SOFT + fray) {
        // Fraying only matters at the surface. On the face of a fall it is larger and falls with the mist.
        float still = fell < 0.99 ? fbm(vec3(place * 16.0, lift * 16.0 - CHURN * uPhase), detail - 1) : 0.0;
        float tumbling = fell > 0.01 ? fbm(vec3(place * 16.0 + 0.43, y * 16.0 / PERIOD + TUMBLE * uPhase), detail - 1) : 0.0;
        under += fray * (2.0 * mix(still, tumbling, fell) - 1.0);
    }
    return vec3(thin, max(top - y, 0.0), under);
}

/**
 * The density, 0..1, `under` blocks below the surface. The mist has no skin: it begins as a haze FUZZ blocks
 * above the surface and thickens slowly at first, so a ray that only clips a billow gathers little, and the
 * billow's edge fades into the air. With a surface that is solid within a few blocks, a pixel at the edge
 * either meets it or steps past it, and the edge breaks up into dots.
 */
float densityAt(float under) {
    float s = smoothstep(-FUZZ, SOFT, under);
    return s * s;
}

/** The density, 0..1, of what mist() found. */
float density(vec3 found) {
    return found.x * densityAt(found.z);
}

/**
 * The mean density between two samples of mist(), taking the depth below the surface to change evenly from
 * one to the other. It does not depend on where in the haze the samples fall, or on whether one of them is
 * in clear air.
 */
float meanDensity(vec3 a, vec3 b) {
    float low = min(a.z, b.z);
    float high = max(a.z, b.z);
    float share = 0.5 * (a.x + b.x);
    if (high - low < 0.01) return share * densityAt(0.5 * (low + high));
    // Clear above the haze, full below the soft edge, and Simpson's rule over what lies between.
    float from = clamp(low, -FUZZ, SOFT);
    float to = clamp(high, -FUZZ, SOFT);
    float between = (to - from) * (densityAt(from) + 4.0 * densityAt(0.5 * (from + to)) + densityAt(to)) / 6.0;
    return share * (between + max(high - max(low, SOFT), 0.0)) / (high - low);
}

/** Henyey-Greenstein phase function, times 4 pi: 1 for light scattered evenly. */
float phase(float towards, float g) {
    float k = 1.0 + g * g - 2.0 * g * towards;
    return (1.0 - g * g) / (k * sqrt(k));
}

/**
 * Share of the sun's light that reaches p through the mist between p and the sun: three samples of the
 * billows towards it, each standing for a longer stretch than the one before.
 */
float sunThrough(vec3 p) {
    float depth = density(mist(p + uLightDir * 5.0, 0)) * 8.0
            + density(mist(p + uLightDir * 14.0, 0)) * 14.0
            + density(mist(p + uLightDir * 34.0, 0)) * 26.0;
    // Light scattered more than once still comes through where the direct light is long gone.
    return 0.75 * exp(-SHADE * depth) + 0.25 * exp(-0.25 * SHADE * depth);
}

// The light of this frame, set by effect(): the sky's and the sun's or moon's on the mist, its own at night,
// and how much brighter the sun's is seen towards it.
vec3 skyOnMist = vec3(0.0);
vec3 sunOnMist = vec3(0.0);
vec3 nightOnMist = vec3(0.0);
float sunSeen = 1.0;

/** `lit` with its brightness rolled off above KNEE towards WHITE, keeping its hue. */
vec3 rollOff(vec3 lit) {
    float l = luminance(lit);
    if (l <= KNEE) return lit;
    float range = WHITE - KNEE;
    return lit * (KNEE + range * (1.0 - exp(-(l - KNEE) / range))) / l;
}

/**
 * The mist's colour where `open` of the sky's light (SKY_DEEP deep down to SKY_TOP at the top) and `direct`
 * of the sun's or moon's reach it. Under a pack with a light card it is what that pack's light makes of the
 * mist, exposed and graded as the rest of its image; otherwise the mist's own light, rolled off.
 */
vec3 lightOnMist(float open, float direct) {
    vec4 card = lightCard(CARD_SUN * sunSeen * direct, CARD_SKY * open * mix(CARD_HOLLOW, 1.0, min(direct, 1.0)));
    if (card.a > 0.5) {
        // The mist's sage only in a light that is near white: on a sunset's gold it is olive.
        float strong = 1.0 - min(card.r, min(card.g, card.b)) / max(max(card.r, max(card.g, card.b)), 1.0e-3);
        vec3 own = mix(MIST, vec3(luminance(MIST)), clamp(2.0 * strong, 0.0, 1.0));
        // No light of its own at night: the pack's moon lights it.
        return own * hueShare(card.rgb, CARD_TINT);
    }
    return rollOff(skyOnMist * open + sunOnMist * direct + nightOnMist);
}

// The biome's fog as it is on the screen, set by effect().
vec3 screenFog = vec3(0.0);

/**
 * The light on the mist at p, camera-relative and `below` blocks under the map's top, where `reaching` of what
 * is there reaches the eye. The sky's light is lost with depth below the top; the sun's on its way through the
 * billows between p and the sun. Deep in the mist that is not worth the samples.
 */
vec3 lightAt(vec3 p, float below, float reaching) {
    float open = exp(-below / AMBIENT_DEPTH);
    float direct = reaching > 0.08 ? sunThrough(p) : 0.0;
    return mix(lightOnMist(mix(SKY_DEEP, SKY_TOP, open), direct), screenFog, uInBiomeFog);
}

/**
 * The mistpool over the block column at `at`, in blocks from the map's corner: x how much of one there is,
 * 0..1, y the height of its surface. Read filtered, so neither has a step from one column to the next.
 */
vec2 poolAt(vec2 at) {
    vec2 inside = clamp(at, vec2(0.5), uMap.zw - 0.5);
    vec3 held = textureLod(uTerrainMap, vec2(inside.x, inside.y + uMap.w) / vec2(uMap.z, 2.0 * uMap.w), 0.0).rgb;
    return vec2(held.g, held.r * 255.0 + held.b + POOL_DEEP);
}

/**
 * How much of the terrain at `hit`, camera-relative and `reach` blocks along the ray, a mistpool hides, 0..1.
 * A pool is height fog: mist under a surface POOL_DEEP blocks over the ground as the map's second tile has
 * it, evened out and without what grows on it, with a density that rises from nothing at the surface to its
 * full value POOL_DEEP below it. That is far too thin for the march, whose mist has no skin and whose steps
 * are longer than the pool is deep, so it is worked out from the terrain: the mist the ray has passed through
 * on its last blocks before the terrain is added up. So whatever stands in a pool, a step in the ground, a
 * block or a blade of grass, goes into it without an edge, and a pool on lower ground lies in front of what
 * stands behind it. Nothing of it is cleared near the camera: it is at the viewer's feet, looked down on,
 * that it is thinnest by itself.
 */
float pool(vec3 hit, vec3 dir, float reach) {
    vec2 at = hit.xz - uMap.xy;
    if (at.x < 1.0 || at.y < 1.0 || at.x > uMap.z - 1.0 || at.y > uMap.w - 1.0) return 0.0;
    // Is there a pool about? Here, or a little in front of what was hit: seen from the side, the hit is on
    // the edge of a column that may have none.
    vec2 here = poolAt(at);
    if (max(here.x, poolAt(at - dir.xz * 0.75).x) <= 0.004) return 0.0;
    float far = 1.0 - smoothstep(POOL_FAR, 1.5 * POOL_FAR, reach);
    if (far <= 0.0) return 0.0;
    // How far back the ray is under the surface: a ray that comes down leaves the mist where it has risen by
    // as much as the terrain is under the surface, and a little more for a surface that rises towards the
    // camera; one that comes up from below has been in it all the way.
    float under = clamp(here.y - (uCameraY + hit.y), 0.0, POOL_UNDER);
    float back = min(dir.y < 0.0 ? (under + 0.4) / max(-dir.y, 1.0e-3) : POOL_BACK, min(POOL_BACK, reach));
    float through = 0.0;
    for (int i = 0; i < POOL_SAMPLES; i++) {
        vec3 q = hit - dir * (back * (float(i) + 0.5) / float(POOL_SAMPLES));
        vec2 held = poolAt(q.xz - uMap.xy);
        float below = held.y - (uCameraY + q.y);
        // Not in a pit or a cellar far under the ground the map has: the mist lies on that ground.
        through += held.x * clamp(below / POOL_DEEP, 0.0, 1.0) * (1.0 - smoothstep(POOL_UNDER, POOL_UNDER + 1.0, below));
    }
    through *= back / float(POOL_SAMPLES);
    // It lies in wisps that drift with the wind and come and go.
    vec2 place = (uNoiseOrigin + hit.xz) / PERIOD - WIND * uPhase;
    float wisps = 0.6 * noise(vec3(place * 6.0, 0.19 + POOL_DRIFT * uPhase))
            + 0.4 * noise(vec3(place * 20.0, 0.57 - POOL_DRIFT * uPhase));
    return far * POOL_MOST * (1.0 - exp(-POOL_EXTINCTION * through * smoothstep(0.2, 0.75, wisps) * 1.6));
}

/** Whether a mistpool lies at `hit`, camera-relative, or just in front of it: pool() gives nothing otherwise. */
bool poolAbout(vec3 hit, vec3 dir) {
    vec2 at = hit.xz - uMap.xy;
    if (at.x < 1.0 || at.y < 1.0 || at.x > uMap.z - 1.0 || at.y > uMap.w - 1.0) return false;
    return max(poolAt(at).x, poolAt(at - dir.xz * 0.75).x) > 0.004;
}

/** One pixel, marched up to sceneDistance(); main() is in effect_main.glsl. */
void effect() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    vec2 ndc = uv * 2.0 - 1.0;
    vec3 dir;

    // Pixels without the effect write zero rather than discarding: the half-resolution path needs their distance.
    fragColor = vec4(0.0);
    fragDistance = beginRay(uv, ndc, dir);
    // The biome's fog has taken over.
    float shown = 1.0 - uInBiomeFog;
    if (shown <= 0.004) return;
    vec2 span = boxSpan(dir);
    span.y = min(min(span.y, fragDistance), FAR);
    // Within the heights that can hold mist.
    float eye = uCameraY + rayOrigin.y;
    if (abs(dir.y) > 1.0e-4) {
        float a = (FLOOR - eye) / dir.y;
        float b = (TOP + RISE - eye) / dir.y;
        span.x = max(span.x, min(a, b));
        span.y = min(span.y, max(a, b));
    } else if (eye < FLOOR || eye > TOP + RISE) {
        span.y = span.x;
    }
    // A ray that meets no mist, to terrain that no mistpool lies on, has nothing to light: most of the
    // pixels of a view from outside the woods, where the mist's box is behind a wall or a mountain.
    bool pooled = uMirror.x < 0.5 && fragDistance < FAR && poolAbout(rayOrigin + dir * fragDistance, dir);
    if (span.y <= span.x && !pooled) return;

    // Lit by the sky from above and by the sun or moon through the mist. Towards the sun its thin edges are
    // bright; away from it a little light comes back. The mist's top faces up and is lit by the sky above it,
    // not by the sky behind it where the pixel is: seen level or from above, that is the horizon, which at
    // sunset is the brightest part of a pack's sky.
    vec3 ambient = skyLight(uAmbient, uLightColor, SKY_ABOVE);
    // The mist takes the sky's brightness and only half of its hue: a blue sky on the sage of the mist
    // would turn it cyan.
    vec3 sky = MIST * hueShare(ambient, SKY_TINT);
    float towards = dot(dir, uLightDir);
    sunSeen = min(0.6 * phase(towards, 0.55) + 0.4 * phase(towards, -0.25), FORWARD_MOST);
    vec3 sun = MIST * SUN_SHARE_MIST * sunLight * sunSeen;
    vec3 night = NIGHT_LIGHT * uGlow;
    skyOnMist = sky;
    sunOnMist = sun;
    nightOnMist = night;
    // The biome's fog as it is on the screen: the game's fog colour, which WynnIris keeps from going black.
    screenFog = uFogColor * max(1.0, FOG_FLOOR / max(luminance(uFogColor), 1.0e-4));

    vec4 cloud;
    float cloudAt = cloudDistance(uv, ndc, dir, cloud);
    vec4 front = vec4(0.0);
    vec3 colour = vec3(0.0);
    float transmittance = 1.0;
    float firstHit = -1.0;

    // Steps are short at the surface and inside the mist and long in the clear air above it, where the last
    // sample tells how far off the surface is. The mist is gathered over the stretch between each sample and
    // the one before, and the last sample is on the terrain. So what a pixel gathers does not hang on where
    // its samples happen to fall: their offset differs from pixel to pixel and stays with the screen, and
    // anything that followed it would be a grain fixed to the screen, strongest where mist is thin in front
    // of a block.
    int steps = min(uSteps * 3 / 2, MAX_STEPS);
    float coarse = 48.0 / float(max(steps, 8));
    float climb = max(abs(dir.y), 0.5);
    float offset = 0.25 + 0.75 * dither(gl_FragCoord.xy);
    float t = span.x;
    float before = t;
    vec3 last = vec3(0.0, 0.0, -1.0);
    vec3 lastLit = vec3(0.0);
    bool lastIn = false;
    for (int i = 0; i < steps && span.y > span.x; i++) {
        int detail = t < 220.0 ? min(uOctaves, 4) : (t < 520.0 ? 2 : 1);
        vec3 here = mist(rayOrigin + dir * t, detail);
        if (i > 0 && last.z <= -FUZZ && here.z > -FUZZ) {
            // Into the mist: the march goes back to where its haze begins and on from there, so the samples
            // inside are at depths that are the same for every pixel. The light falls off within a few
            // blocks; lit at depths that differed, the mist would be grainy.
            float a = before;
            float b = t;
            float za = last.z + FUZZ;
            float zb = here.z + FUZZ;
            bool side = last.y < 0.0;
            vec3 inside = here;
            // Halved first: where the mist ends in a wall, at its outline or against a mountain, the depth
            // jumps between the two samples and tells nothing of where.
            for (int k = 0; k < 5; k++) {
                float m = k < 3 || side ? 0.5 * (a + b) : a + (b - a) * za / (za - zb);
                here = mist(rayOrigin + dir * m, detail);
                if (here.z > -FUZZ) {
                    b = m;
                    zb = here.z + FUZZ;
                    inside = here;
                } else {
                    a = m;
                    za = here.z + FUZZ;
                    side = here.y < 0.0;
                }
            }
            if (side) {
                // In through the mist's side, at its outline, which is no surface: the mist begins there at
                // whatever depth below its surface that is.
                t = b;
                here = inside;
            } else {
                t = a + (b - a) * za / (za - zb);
                here.z = 0.01 - FUZZ;
            }
        }
        // Before the light's samples: they set them too.
        float higher = slack;
        float whole = clearRange;
        vec3 p = rayOrigin + dir * t;
        bool hereIn = here.z > -FUZZ && here.x > 0.004;
        // Worked out at every sample in the mist, also at one whose stretches gather nothing: putting it off
        // until a stretch needed it made the march slower, not faster (2026-12-05, 0.3 ms of 1.2 at 1920x1080).
        vec3 lit = vec3(0.0);
        if (hereIn) lit = lightAt(p, here.y, transmittance);
        if (lastIn || hereIn) {
            float stretch = t - before;
            float d = meanDensity(last, here) * mix(NEAR_CLEAR, 1.0, smoothstep(2.0, whole, 0.5 * (before + t)));
            float alpha = 1.0 - exp(-d * EXTINCTION * stretch);
            if (alpha > 0.0005) {
                float from = last.z > -FUZZ ? before : before + stretch * (last.z + FUZZ) / (last.z - here.z);
                gather(front, colour, transmittance, from, cloudAt);
                if (firstHit < 0.0) firstHit = from;
                colour += transmittance * alpha * (lastIn && hereIn ? 0.5 * (lastLit + lit) : (hereIn ? lit : lastLit));
                transmittance *= 1.0 - alpha;
            }
        }
        if (t >= span.y || transmittance < 0.02) break;
        float least = (1.2 + 0.011 * t) * coarse;
        float dt = here.z > -FUZZ ? 1.6 * least : clamp(-0.7 * (here.z + higher + FUZZ) / climb, least, 12.0 * least + 4.0);
        // Only the first step is offset: it shifts all that follow.
        if (i == 0) dt *= offset;
        before = t;
        last = here;
        lastLit = lit;
        lastIn = hereIn;
        t = min(t + dt, span.y);
    }

    // A mistpool on the terrain this pixel shows, behind whatever the march gathered.
    if (pooled && transmittance > 0.02) {
        vec3 hit = rayOrigin + dir * fragDistance;
        float lying = pool(hit, dir, fragDistance);
        if (lying > 0.004) {
            gather(front, colour, transmittance, fragDistance, cloudAt);
            if (firstHit < 0.0) firstHit = fragDistance;
            // Lit as the top of the mist is, and shaded by the mist that stands between it and the sun.
            vec3 lit = lightOnMist(SKY_TOP, sunThrough(hit + vec3(0.0, 1.0, 0.0)));
            colour += transmittance * lying * mix(lit, screenFog, uInBiomeFog);
            transmittance *= 1.0 - lying;
        }
    }

    float alpha = 1.0 - transmittance;
    if (alpha < 0.004) return;
    gather(front, colour, transmittance, INF, cloudAt);
    float keep = shown * min(1.0, MAX_OPACITY / alpha);
    // Aerial perspective, a shader pack's fog, and any cloud the mist is behind.
    float haze = 1.0 - exp(-max(firstHit, 0.0) * 0.00022);
    fragColor = underClouds(vec4(colour, alpha) * keep, front * keep, haze, cloud, rayOrigin + dir * max(firstHit, 0.0));
}

#include "effect_main.glsl"
