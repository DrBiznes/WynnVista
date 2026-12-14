// Shared by both smoke plume styles: where the column is and how dense its smoke is. Include after scene.glsl.

uniform vec3 uVent;           // crater vent, camera-relative
uniform vec3 uShape;          // x: column height, y: radius at the vent, z: radius at the top
uniform vec2 uDrift;          // how far the top has blown downwind
uniform float uScroll;        // blocks the noise pattern has risen
uniform float uThin;          // added to the threshold the noise has to beat: above 0 thins the smoke, below 0 thickens it
uniform vec4 uRing;           // the smoke ring. x: height of its core above the vent, y: radius of the circle the core lies on, z: radius of the tube of smoke around the core, w: how much of it there is, 0 for none

const float NOISE_PERIOD = 1280.0;      // blocks per noise texture repeat at the base octave

// Under a pack with a light card (lightOn() in scene.glsl): how much of the pack's sun or moon light and of
// its sky light a full share of the smoke's is, and the share of that light's hue the smoke takes on. The
// shares are low because ash is grey: a grey surface looks as a white one does in less light, and the card
// holds the pack's tone curve, which a grey laid over a brightly lit white would not follow. With 0.7 and 1
// the plume was as bright in shade as in the sun, a pale olive at sunset and lit up at night.
const vec3 CARD = vec3(0.35, 0.5, 0.5);

const float RING_FLAT = 0.7;            // the ring's tube is this much lower than it is wide
const float RING_ROLLS = 3.0;           // whole turns the ring's smoke rolls about its core per repeat of uScroll

/**
 * Position inside the bent, widening column: x = distance from the axis as a fraction of the radius,
 * y = height as a fraction of the column, zw = offset from the axis. x >= 1 means outside.
 */
vec4 column(vec3 q) {
    float u = q.y / uShape.x;
    if (u <= 0.0 || u >= 1.0) return vec4(2.0, u, 0.0, 0.0);
    vec2 off = q.xz - uDrift * u * u;
    return vec4(length(off) / mix(uShape.y, uShape.z, pow(u, 0.85)), u, off);
}

/**
 * Position against the smoke ring, which is centred on the column's axis at its height: x = distance from the
 * ring's core as a fraction of the tube's radius, yz = offset from the ring's axis. x >= 1 means outside.
 */
vec3 ring(vec3 q) {
    if (uRing.w <= 0.0) return vec3(2.0, 0.0, 0.0);
    float u = uRing.x / uShape.x;
    vec2 off = q.xz - uDrift * u * u;
    vec2 core = vec2(length(off) - uRing.y, (q.y - uRing.x) / RING_FLAT);
    return vec3(length(core) / uRing.z, off);
}

float columnDensity(vec3 q, int octaves) {
    vec4 c = column(q);
    float r = c.x;
    float u = c.y;
    if (r >= 1.0) return 0.0;

    // Smoke survives where the noise beats a threshold that rises towards the edge and with height,
    // so the outline is lumpy and the top breaks into drifting puffs instead of ending in a cap.
    float threshold = r * r * 0.62 + u * 0.16 + smoothstep(0.55, 1.0, u) * 0.5 - 0.02 + uThin;
    if (threshold >= 1.0) return 0.0;

    // The pattern lives in column-local space and scrolls upward, so billows follow the bend of the column.
    // Billows are small in the narrow throat and grow with the column, as eddies do in a real plume.
    vec3 s = vec3(c.z, q.y - uScroll, c.w) / NOISE_PERIOD;
    float wide = smoothstep(0.04, 0.4, u);
    float n = 0.0;
    if (wide < 1.0) n += (1.0 - wide) * fbm(s * 4.0, octaves);
    if (wide > 0.0) n += wide * fbm(s + vec3(0.5), octaves);

    float d = smoothstep(0.0, 0.26, n - threshold);
    return d * smoothstep(0.0, 0.025, u) * mix(1.0, 0.4, u);
}

float ringDensity(vec3 q, int octaves) {
    vec3 g = ring(q);
    if (g.x >= 1.0) return 0.0;

    // As in the column, but the threshold rises away from the core, and everywhere as the ring breaks up.
    float threshold = g.x * g.x * 0.55 + (1.0 - uRing.w) * 0.6 + 0.08;
    if (threshold >= 1.0) return 0.0;

    // The pattern is wrapped around the core and rolls about it, up through the hole and down the outside,
    // as the smoke of a smoke ring does. It is laid out from the direction to the axis, not the angle
    // around it, so it has no seam.
    float len = length(g.yz);
    vec2 core = vec2(len - uRing.y, (q.y - uRing.x) / RING_FLAT);
    float turn = uScroll / NOISE_PERIOD * 6.2831853 * RING_ROLLS;
    vec2 rolled = vec2(cos(turn) * core.x - sin(turn) * core.y, sin(turn) * core.x + cos(turn) * core.y);
    vec2 spoke = g.yz / max(len, 1.0e-3) * (uRing.y + rolled.x);
    float n = fbm(vec3(spoke.x, rolled.y, spoke.y) / NOISE_PERIOD * 2.0 + vec3(0.25), octaves);
    return smoothstep(0.0, 0.26, n - threshold) * 0.75;
}

/** Smoke density at q, a position relative to the vent. */
float density(vec3 q, int octaves) {
    return max(columnDensity(q, octaves), ringDensity(q, octaves));
}
