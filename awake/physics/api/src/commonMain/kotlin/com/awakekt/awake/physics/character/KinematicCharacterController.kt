/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.physics.character

import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.physics.BodyHandle
import com.awakekt.awake.physics.CapsuleShape
import com.awakekt.awake.physics.CollisionLayer
import com.awakekt.awake.physics.CollisionLayers
import com.awakekt.awake.physics.InvalidShapeCastResultException
import com.awakekt.awake.physics.MotionType
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.physics.ShapeCastHit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How a character is shaped and what it is willing to walk on.
 *
 * @property shape the capsule swept through the world. Its origin is the capsule's centre, so a
 *   character standing on the ground has its position half its height above the surface.
 * @property slopeLimitRadians the steepest ground still counted as standing on. Anything steeper
 *   is a wall: the character slides down it rather than walking up it.
 * @property skinWidth how far the character is held off a surface after a contact. Without it,
 *   the next sweep starts exactly touching, and a sweep that begins in contact reports a
 *   zero-distance hit forever.
 * @property maxSlideIterations how many times one move may be redirected. Each iteration is a
 *   sweep; four covers a corner (two walls) with room to spare, and the cap is what stops a
 *   wedge from spinning here indefinitely.
 * @property groundProbeDistance how far below the character to look for ground after moving.
 * @property stepHeight the tallest obstruction the character walks up instead of into. Kerbs and
 *   stairs are walls to a swept capsule, so without this it stops at every one of them. Keep it
 *   below the capsule's radius or the character climbs surfaces it should not.
 * @property stepDownDistance how far the character reaches down for ground it has walked off the
 *   edge of. This is what keeps it attached going downhill rather than airborne for a frame at a
 *   time, which reads as a stutter and interrupts anything gated on being grounded.
 * @property crouchHalfHeight the cylinder half-height to shrink to when crouching, or null for a
 *   character that cannot crouch. The capsule keeps its radius, so this is the only dimension that
 *   changes -- and it must be smaller than [shape]'s own half-height to be a crouch at all.
 * @property innerBody whether the character carries a kinematic body of its own, so sensors and
 *   queries can see it. A controller moves by sweeping shapes, which leaves Jolt with no body to
 *   report contacts about -- without this a trigger volume cannot detect the player at all.
 */
data class CharacterConfig(
    val shape: CapsuleShape,
    val slopeLimitRadians: Float = DEFAULT_SLOPE_LIMIT_RADIANS,
    val skinWidth: Float = DEFAULT_SKIN_WIDTH,
    val maxSlideIterations: Int = DEFAULT_MAX_SLIDE_ITERATIONS,
    val groundProbeDistance: Float = DEFAULT_GROUND_PROBE_DISTANCE,
    val stepHeight: Float = DEFAULT_STEP_HEIGHT,
    val stepDownDistance: Float = DEFAULT_STEP_HEIGHT,
    val crouchHalfHeight: Float? = null,
    /**
     * Whether the character carries a body of its own, so the rest of the simulation can see it.
     *
     * A controller moves by sweeping shapes, which means Jolt has no body to report contacts
     * *about* -- so without this a sensor cannot detect the player, and every trigger volume in a
     * game is deaf to the one thing it exists for. The body is kinematic and follows the character;
     * the controller's own sweeps ignore it, which is the whole reason this needed
     * `PhysicsWorld.shapeCast`'s `ignore` before it could exist.
     *
     * It is solid, so other bodies collide with it -- but **this does not give pushing for free**,
     * which is the obvious guess and is wrong. The controller sweeps and refuses to move into a
     * crate, so the kinematic body never drives through one and there is no contact to solve.
     * Shoving things is still the caller's job, through the impulse it applies on [onContact].
     *
     * Off by default: a controller in a scene with no triggers does not need the body, and one
     * body per character is not free.
     */
    val innerBody: Boolean = false,
) {
    init {
        require(skinWidth > 0f) { "skinWidth must be positive: $skinWidth" }
        require(maxSlideIterations > 0) { "maxSlideIterations must be positive: $maxSlideIterations" }
        require(groundProbeDistance > 0f) { "groundProbeDistance must be positive: $groundProbeDistance" }
        require(stepHeight >= 0f) { "stepHeight cannot be negative: $stepHeight" }
        require(stepDownDistance >= 0f) { "stepDownDistance cannot be negative: $stepDownDistance" }
        crouchHalfHeight?.let {
            require(it > 0f && it < shape.halfHeight) {
                "crouchHalfHeight must be positive and shorter than the standing half-height " +
                    "(${shape.halfHeight}): $it"
            }
        }
    }

    /** Ground is walkable when its normal is at least this upright -- compared once, not per hit. */
    internal val minWalkableNormalY: Float = cos(slopeLimitRadians)

    private companion object {
        const val DEFAULT_SLOPE_LIMIT_RADIANS = 0.7853982f // 45 degrees
        const val DEFAULT_SKIN_WIDTH = 0.02f
        const val DEFAULT_MAX_SLIDE_ITERATIONS = 4
        const val DEFAULT_GROUND_PROBE_DISTANCE = 0.1f
        const val DEFAULT_STEP_HEIGHT = 0.3f
    }
}

/**
 * Moves a character through the world by sweeping and sliding, without handing it to the solver.
 *
 * This is Awake's own controller rather than a binding to Jolt's `CharacterVirtual`
 * (see docs/decisions/D29-physics-own-engine-exit-criteria.md):
 * collide-and-slide is sweep, project, repeat, and it needs exactly one thing from a backend --
 * [PhysicsWorld.shapeCast]. Written once here, it behaves identically on all four backends and
 * is testable against a stub world, where a binding would have been three implementations with
 * three sets of quirks.
 *
 * Kinematic means the simulation never pushes this character: it goes where [move] puts it. That
 * is what makes character motion predictable, and it is why gravity is the caller's business --
 * this class integrates nothing. A caller accumulates its own vertical velocity, hands the whole
 * displacement to [move], and reads [isGrounded] to decide whether to keep accumulating.
 *
 * Kerbs and stairs are handled by stepping rather than by sliding: a swept capsule meets a riser
 * as a vertical wall, so [CharacterConfig.stepHeight] and [CharacterConfig.stepDownDistance] are
 * what separate walking up a staircase from standing at the bottom of one.
 *
 * A moving platform is carried through [groundVelocity], which a caller adds to the displacement
 * it asks for. Crouching is the remaining gap.
 */
@Suppress("TooManyFunctions") // Move, crouch, stand, teleport: the surface a character needs.
class KinematicCharacterController(
    private val world: PhysicsWorld,
    private val config: CharacterConfig,
    position: Vec3f = Vec3f(0f, 0f, 0f),
) {
    /** Where the character is now. Mutated in place by [move] rather than replaced. */
    val position: Vec3f = Vec3f(position.x, position.y, position.z)

    /**
     * The character's own body, when [CharacterConfig.innerBody] asked for one.
     *
     * Kinematic, so it pushes and is not pushed, and excluded from every sweep this controller
     * makes -- a body at the character's own position is nearer than anything else, so a sweep
     * that could see it would stop dead on the first frame.
     *
     * **Whoever builds this controller owns destroying it**, through [dispose]. Nothing else will:
     * the body outlives the controller in the `PhysicsWorld`, invisible and unreachable.
     */
    var body: BodyHandle? = if (config.innerBody) {
        world.createBody(
            config.shape,
            this.position,
            Quat.IDENTITY,
            MotionType.KINEMATIC,
        )
    } else {
        null
    }
        private set

    /**
     * Whether the last [move] ended on ground flat enough to stand on, or wedged between two faces
     * too steep to stand on that hold it up together, such as the bottom of a V.
     */
    var isGrounded: Boolean = false
        private set

    /** Whether the last [move] rose off the ground faster than the ground itself moves. */
    private var leftGround = false

    /**
     * The surface [isGrounded] refers to; meaningless when not grounded. In a V, the combined normal
     * of its two faces.
     */
    val groundNormal: Vec3f = Vec3f(0f, 1f, 0f)

    /**
     * The body underfoot, or `null`. A caller reads its velocity through
     * [PhysicsWorld.getLinearVelocity] to ride a moving platform.
     */
    var groundBody: BodyHandle? = null
        private set

    /**
     * How fast the ground underfoot is moving, in world units per second. Zero when airborne or
     * standing on something static.
     *
     * Reported rather than applied, for the same reason gravity is: [move] only ever removes
     * motion from what it was handed, and a controller that quietly added some would break the
     * one guarantee that makes it predictable. A caller carries a character along by adding this
     * to the displacement it asks for -- which is also where it decides whether a lift should drag
     * someone who is walking against it.
     *
     * Known limit: `getLinearVelocity` allocates a vector per call, so this costs one per grounded
     * character per step. Removing it needs an in-place read on four backends, which is worth
     * doing when a profile says so and not before.
     */
    val groundVelocity: Vec3f = Vec3f(0f, 0f, 0f)

    /**
     * Called for each body the character is stopped by during a [move], with the contact normal.
     *
     * Reported rather than acted on. Whether walking into a crate should shove it, how hard, and
     * whether that crate is even the kind of thing that moves are all game rules, and a kinematic
     * controller that guessed at them would be applying impulses to terrain. The caller knows
     * which bodies are dynamic; this only knows what it hit.
     *
     * The normal points out of the surface, back toward the character, so a caller pushing a body
     * away from itself pushes along its negation.
     */
    var onContact: ((body: BodyHandle, normal: Vec3f) -> Unit)? = null

    /** What the last [move] or [moveFree] ran into, and whether anything lay below it after. */
    val lastContact: CharacterContact = CharacterContact()

    /** Whether the character is currently the shorter shape. */
    var isCrouching: Boolean = false
        private set

    /** The capsule being swept right now -- the standing one, or the crouched one. */
    private var activeShape: CapsuleShape = config.shape

    /** The crouched capsule, built once: same radius, shorter cylinder. */
    private val crouchedShape: CapsuleShape? = config.crouchHalfHeight?.let {
        CapsuleShape(halfHeight = it, radius = config.shape.radius)
    }

    /**
     * The cylinder half-height of a shorter capsule for [moveFree] to sweep, or null to fly with the
     * walking one. A flyer then fits under arches and low overhangs the walking capsule catches on.
     *
     * Only the height changes; the radius stays. As with a crouch, the feet stay where they are: the
     * first [moveFree] shrinks to it, which always fits, and the first [move] after grows back, swept
     * for headroom as [standUp] is. With no room, [move] walks with the short capsule and tries again
     * on every move, so a flyer that lands under an arch straightens once it walks out from under it.
     *
     * Must be positive and shorter than [CharacterConfig.shape]'s half-height. A change takes effect
     * the next time free motion starts. Not part of [CharacterConfig], whose constructor is published.
     */
    var freeHalfHeight: Float? = null
        set(value) {
            value?.let {
                require(it > 0f && it < config.shape.halfHeight) {
                    "freeHalfHeight must be positive and shorter than the standing half-height " +
                        "(${config.shape.halfHeight}): $it"
                }
            }
            if (value != field) freeShape = value?.let { CapsuleShape(halfHeight = it, radius = config.shape.radius) }
            field = value
        }

    /** The capsule [freeHalfHeight] describes, built when it's set rather than on every move. */
    private var freeShape: CapsuleShape? = null

    /** Whether the character is the shorter capsule [freeHalfHeight] asked for. */
    var isFreeShape: Boolean = false
        private set

    /**
     * Whether [moveFree] collides with moving bodies -- kinematic and dynamic ones, such as other
     * characters' own bodies, crates and moving platforms -- as well as with static geometry. True by
     * default.
     *
     * False sweeps static geometry only: walls, floors, ceilings and terrain still stop a free
     * character, and everything that moves is passed through. That is every moving body, not only
     * characters: [PhysicsWorld.shapeCast] filters by one layer rather than by a set, so "static only"
     * can be asked for and "everything but characters" can't. [move] always collides with everything.
     */
    var freeCollidesWithMoving: Boolean = true

    /** The one layer this move's sweeps are limited to, or null for every layer; see [freeCollidesWithMoving]. */
    private var sweepLayer: CollisionLayer? = null

    /**
     * The layer the controller's rays look for static ground on: the guard that stops a push out of
     * an overlap short of static ground, [liftOutOf]'s search for the terrain's surface, and
     * [groundHeightBelow]. [CollisionLayers.World], where static bodies go by default, unless a game
     * puts its static geometry on a layer of its own and sets that here.
     *
     * Null looks at every layer. The rays always skip the controller's own [body], so they see
     * through the character itself, but with no layer they also stop on moving bodies: other
     * characters, crates and platforms. A ray filters by one layer rather than by a set, so "every
     * static layer" can't be asked for (#1241).
     */
    var staticLayer: CollisionLayer? = CollisionLayers.World

    // Scratch, reused every call: move() runs per character per fixed step forever, and these
    // would otherwise be garbage at exactly the rate the game is played.
    private val remaining = Vec3f()
    private val target = Vec3f()
    private val scratch = Vec3f()
    private val safePosition = Vec3f(0f, 0f, 0f)
    private val queryFrom = Vec3f(0f, 0f, 0f)
    private var reportedInvalidContact = false
    private val logger = Logger("PhysicsCharacter")

    // Where a step-up probe started, so a failed one can be undone rather than half-applied.
    private val savedPosition = Vec3f()
    private val savedRemaining = Vec3f()

    /** The horizontal heading of a step probe, so its extra reach can be taken back after. */
    private val stepDirection = Vec3f()

    // Ground support: the steep face a probe found, and the normal the character stands on --
    // the ground's own, or the combined normal of the two steep faces of a V it is wedged in.
    private val steepNormal = Vec3f(0f, 1f, 0f)
    private val supportNormal = Vec3f(0f, 1f, 0f)

    /** Where [liftOutOf] searches from, then where it puts the character. */
    private val liftTarget = Vec3f()

    /** The unit direction of a push out of an overlap. */
    private val pushDirection = Vec3f(0f, 1f, 0f)

    /** Where [groundHeightBelow] casts its ray from. */
    private val rayOrigin = Vec3f()

    /**
     * Shrinks to the crouched capsule, keeping the feet where they are.
     *
     * Always allowed: there is no such thing as being too cramped to crouch. Does nothing if the
     * character is already crouching, or if [CharacterConfig.crouchHalfHeight] was never set. While
     * the free capsule ([freeHalfHeight]) is in use it keeps that one, and the move that ends free
     * motion becomes the crouched capsule instead of the standing one.
     */
    fun crouch() {
        val crouched = crouchedShape ?: return
        if (isCrouching) return
        isCrouching = true
        if (!isFreeShape) resizeTo(crouched)
    }

    /**
     * Stands back up, if there is room, and reports whether it happened.
     *
     * The headroom test is a sweep of the crouched capsule straight up by twice the height it
     * would gain: that puts the swept shape's top exactly where the standing capsule's top would
     * be, so anything in the way is something the character's head would occupy. A caller that
     * ignores the answer and stands anyway puts the capsule inside the ceiling, which is the one
     * state a swept character cannot recover from.
     *
     * Holding crouch is therefore the caller's job: try this every frame while the key is up, and
     * the character stands the moment it walks out from under something.
     *
     * While the free capsule ([freeHalfHeight]) is in use, this only changes the capsule the move
     * that ends free motion grows back to, and reports true; that move tests the headroom.
     */
    fun standUp(): Boolean = try {
        tryStandUp()
    } catch (failure: InvalidShapeCastResultException) {
        reportInvalidContact(failure)
        false
    }

    private fun tryStandUp(): Boolean {
        val stood = !isCrouching || isFreeShape || fitsGrownTo(config.shape)
        if (stood && isCrouching && !isFreeShape) resizeTo(config.shape)
        if (stood) isCrouching = false
        return stood
    }

    /**
     * Whether the character has room to become [shape], of the same radius, with its feet where they
     * are. A shorter one always has. A taller one has when the current capsule, swept straight up by
     * twice the height it would gain, meets nothing: that puts its top where the taller one's top
     * would be, so anything in the way is something the character's head would occupy.
     */
    private fun fitsGrownTo(shape: CapsuleShape): Boolean {
        val gain = shape.halfHeight - activeShape.halfHeight
        if (gain <= 0f) return true
        target.set(position)
        target.y += gain * 2f
        return cast() == null
    }

    /**
     * Becomes [shape], of the same radius, keeping the feet where they are.
     *
     * A capsule's origin is its centre, so resizing it without moving it leaves the character
     * hovering, or sunk, by the difference in half-height. Feet stay planted instead, which is what
     * a crouch looks like.
     */
    private fun resizeTo(shape: CapsuleShape) {
        position.y += shape.halfHeight - activeShape.halfHeight
        activeShape = shape
    }

    /** Shrinks or grows to the free capsule, keeping the feet in place, if there is room. */
    private fun enterFreeShape() {
        val free = freeShape ?: return
        if (fitsGrownTo(free)) {
            resizeTo(free)
            isFreeShape = true
        }
    }

    /** Back to the capsule free motion replaced, crouched or standing, if there is room. */
    private fun leaveFreeShape() {
        val resting = if (isCrouching) crouchedShape ?: config.shape else config.shape
        if (fitsGrownTo(resting)) {
            resizeTo(resting)
            isFreeShape = false
        }
    }

    /**
     * The height of the first static surface straight below the character, such as terrain, a floor
     * or a rooftop, or null when there is none within [maxDistance] of its feet.
     *
     * One ray, down from the capsule's centre, against [staticLayer] only: the character's own body,
     * other characters, crates and platforms are passed through, so a flyer above a crowd still learns
     * its height above the ground. A ray from inside a static body stops at once, so a character sunk
     * into one gets its own centre back.
     *
     * Costs a ray per call, and the hit is allocated. The controller never calls it; it is for an
     * altimeter, a landing check, or a shadow under a flyer.
     */
    fun groundHeightBelow(maxDistance: Float): Float? {
        require(maxDistance >= 0f) { "maxDistance cannot be negative: $maxDistance" }
        rayOrigin.set(position)
        val reach = activeShape.halfHeight + activeShape.radius + maxDistance
        val hit = world.raycast(rayOrigin, DOWN, reach, staticLayer, ignore = body) ?: return null
        return rayOrigin.y - hit.distance
    }

    /** Places the character without sweeping. For spawning, not for movement. */
    fun teleport(to: Vec3f) {
        position.set(to)
        isGrounded = false
        groundBody = null
        groundVelocity.set(0f, 0f, 0f)
        // Rebuilt rather than driven there. `moveKinematic` derives a velocity from the distance
        // and the step, so carrying a body across a respawn would send it through the level at
        // whatever speed that implies, shoving everything on the way.
        body?.let { existing ->
            world.destroyBody(existing)
            body = world.createBody(config.shape, position, Quat.IDENTITY, MotionType.KINEMATIC)
        }
    }

    /**
     * Places the character without sweeping, as [teleport] does, and when [findGround], looks straight
     * down for something to stand on there, as the end of a [move] does, without settling onto it.
     *
     * For putting a character back where an earlier step left it, such as a server replaying inputs
     * from that step. After a plain [teleport] it isn't grounded until its next move, so a caller that
     * jumps only from the ground can't jump on that move. Placed in mid-air, it isn't grounded either way.
     *
     * Costs one sweep down when [findGround], two on ground too steep to stand on.
     */
    fun teleport(to: Vec3f, findGround: Boolean) {
        teleport(to)
        if (findGround) standOnGroundBelow()
    }

    /** Takes what the probe finds below as the ground it stands on, if that holds the character up. */
    private fun standOnGroundBelow() {
        val hit = probeGround() ?: return
        if (!isSupportedBy(hit)) return
        val velocity = world.getLinearVelocity(hit.handle)
        isGrounded = true
        groundNormal.set(supportNormal)
        groundBody = hit.handle
        groundVelocity.set(velocity.x, velocity.y, velocity.z)
    }

    /**
     * Puts the character back on top of [terrain] if it's under it, and reports whether it did.
     *
     * Under means the capsule's centre is below the terrain's surface at its x and z, where the
     * terrain covers that spot. A capsule only partly in the ground isn't under it: a move pushes
     * that one out. A capsule wholly under a heightfield can't be pushed out. The heightfield is
     * solid only from above, so the capsule falls, or rests on something buried, for good (#1209).
     *
     * Lifted, it's placed a skin width above the surface, as [teleport] places it, ground state
     * cleared. A caller carrying a fall speed drops it.
     *
     * Costs one ray, plus one for each body standing on the terrain at that spot, unless the
     * capsule is above [TerrainCollider.top] or off the terrain, which costs nothing. A caller runs
     * it for a character that isn't standing on [terrain]; one that is can't be under it.
     */
    fun liftOutOf(terrain: TerrainCollider): Boolean {
        val halfExtent = activeShape.halfHeight + activeShape.radius
        val clearOfIt = position.y - halfExtent > terrain.top || !terrain.covers(position.x, position.z)
        val surface = if (clearOfIt) null else terrain.surfaceAt(world, position.x, position.z, liftTarget, staticLayer, body)
        val under = surface != null && position.y < surface
        if (surface != null && under) {
            liftTarget.set(position.x, surface + halfExtent + config.skinWidth, position.z)
            teleport(liftTarget)
        }
        return under
    }

    /**
     * Destroys the character's own body, if it has one.
     *
     * Nothing else does. A controller dropped without this leaves a kinematic body standing where
     * the character was, still solid and still tripping every trigger it overlaps.
     */
    fun dispose() {
        body?.let(world::destroyBody)
    }

    /**
     * Carries the inner body along to where the character now is.
     *
     * `moveKinematic` rather than a position write, so Jolt derives the velocity needed to arrive
     * and solves contacts with the body genuinely moving -- which is what lets it push a crate
     * instead of teleporting through it. A zero delta is a teleport, and is what [teleport] wants.
     */
    private fun syncBody(deltaTime: Float) {
        val handle = body ?: return
        world.moveKinematic(handle, position, Quat.IDENTITY, deltaTime)
    }

    /**
     * Sweeps [motion] and slides along whatever stops it, then refreshes the ground state.
     *
     * Each iteration sweeps what is left of the motion, advances to the first contact, and turns
     * the rest of the motion along the surface instead of into it -- so a character walking into
     * a wall at an angle keeps moving along the wall rather than stopping dead. Motion is only
     * ever removed, never added, so sliding cannot accelerate the character.
     *
     * A character found already inside something, by a sweep or the ground probe starting out
     * overlapping it, is moved out along that contact by the overlap depth -- at most once per move,
     * and never further than its own size -- and the sweep or probe runs again from there.
     *
     * A character that stands still makes no sweep at all: grounded, asked to move less than a sweep is
     * worth, on a body the simulation isn't moving, it keeps the ground state it has. A ground body that
     * starts to move, such as a lift setting off, is active, and the probe runs again from that step.
     * Known limit: ground destroyed under a character that stands still holds it up until it moves.
     *
     * A character still the short free capsule ([freeHalfHeight]) grows back to its walking one
     * first, swept for headroom; with no room it walks short and tries again on the next move.
     */
    fun move(motion: Vec3f, deltaTime: Float = DEFAULT_SYNC_DELTA) {
        safePosition.set(position)
        lastContact.clear()
        try {
            // Resized before the move, so a move that fails falls back to the resized position.
            if (isFreeShape) {
                leaveFreeShape()
                safePosition.set(position)
            }
            moveChecked(motion, deltaTime)
            reportedInvalidContact = false
        } catch (failure: InvalidShapeCastResultException) {
            dropFailedMove(failure)
        }
    }

    /**
     * Sweeps [motion] in any direction and slides along whatever stops it, as [move] does, but with
     * no notion of ground: no step-up, no settling onto ground, no snapping down after it, and no
     * slope limit, since nothing is walked on. For a character that swims, flies or floats, whose
     * caller owns its whole velocity, gravity included or not.
     *
     * Leaves the character not grounded, with no ground body or ground velocity, and reports the
     * first contact and whether anything lies below in [lastContact]. Walls, floors, ceilings and
     * terrain still stop it; depenetration still pushes it out of an overlap once per move. The
     * capsule stays upright: orientation is the caller's.
     *
     * Sweeps the shorter capsule [freeHalfHeight] asks for, if set, and passes through moving bodies
     * when [freeCollidesWithMoving] is false.
     */
    fun moveFree(motion: Vec3f, deltaTime: Float = DEFAULT_SYNC_DELTA) {
        safePosition.set(position)
        lastContact.clear()
        clearGround()
        sweepLayer = if (freeCollidesWithMoving) null else CollisionLayers.World
        try {
            if (!isFreeShape) {
                enterFreeShape()
                safePosition.set(position)
            }
            sweepAndSlide(motion, wasGrounded = false)
            lastContact.below(probeGround() != null)
            syncBody(deltaTime)
            reportedInvalidContact = false
        } catch (failure: InvalidShapeCastResultException) {
            dropFailedMove(failure)
        } finally {
            sweepLayer = null
        }
    }

    /**
     * No inner-body synchronization has happened yet. Drops the displacement for this character,
     * clears uncertain ground, and lets the caller keep stepping others.
     */
    private fun dropFailedMove(failure: InvalidShapeCastResultException) {
        position.set(safePosition)
        remaining.set(0f, 0f, 0f)
        clearGround()
        reportInvalidContact(failure)
    }

    private fun clearGround() {
        isGrounded = false
        groundBody = null
        groundNormal.set(0f, 1f, 0f)
        groundVelocity.set(0f, 0f, 0f)
        leftGround = false
    }

    private fun reportInvalidContact(failure: InvalidShapeCastResultException) {
        if (!reportedInvalidContact) {
            reportedInvalidContact = true
            logger.error(failure) { "Blocked character contact from=$queryFrom to=$target: ${failure.message}" }
        }
    }

    private fun cast(): ShapeCastHit? {
        queryFrom.set(position)
        return world.shapeCast(activeShape, position, target, onlyLayer = sweepLayer, ignore = body)
    }

    private fun moveChecked(motion: Vec3f, deltaTime: Float) {
        if (standsStill(motion)) {
            lastContact.below(true)
            syncBody(deltaTime)
            return
        }
        val wasGrounded = isGrounded
        val depenetrated = sweepAndSlide(motion, wasGrounded)
        val risingSpeed = if (deltaTime > 0f) motion.y / deltaTime else 0f
        updateGroundState(
            ascending = motion.y > MIN_MOTION,
            risingSpeed = risingSpeed,
            mayDepenetrate = !depenetrated,
        )
        if (wasGrounded && !isGrounded && !leftGround) snapDownToGround()
        syncBody(deltaTime)
    }

    /**
     * The collide-and-slide loop shared by [move] and [moveFree]; reports whether it pushed the
     * character out of an overlap. Steps up only when [wasGrounded].
     */
    private fun sweepAndSlide(motion: Vec3f, wasGrounded: Boolean): Boolean {
        remaining.set(motion)
        var iterations = 0
        var blocked = true
        var depenetrated = false
        while (blocked && iterations < config.maxSlideIterations && remaining.length3() > MIN_MOTION) {
            target.set(position).add(remaining)

            val hit = cast()
            if (hit == null) {
                position.set(target)
                blocked = false
            } else {
                // Inside it rather than arriving at it: out first, then the same motion is swept
                // again from clear space. Once per move, so contacts that keep reporting an
                // overlap cannot carry the character further than its own size in one step.
                val pushedOut = !depenetrated && depenetrate(hit)
                if (pushedOut) {
                    depenetrated = true
                    lastContact.record(hit)
                } else {
                    stepOrSlide(hit, wasGrounded)
                }
                iterations++
            }
        }
        return depenetrated
    }

    /** What a contact the character arrives at does to the move: stepped over, or slid along. */
    private fun stepOrSlide(hit: ShapeCastHit, wasGrounded: Boolean) {
        // Try to walk over it before deciding to slide along it. Only from the ground: stepping in
        // mid-air is climbing, and only over walls, since a walkable slope is something to walk up
        // rather than step onto.
        val stepped = wasGrounded &&
            hit.normal.y < config.minWalkableNormalY &&
            tryStepUp()
        if (!stepped) {
            // Recorded before the slide, so a caller sees the surface it met, not the turn it made.
            lastContact.record(hit)
            slideAlong(hit.normal, hit.fraction)
            onContact?.invoke(hit.handle, hit.normal)
        }
    }

    /** Whether [motion] leaves a grounded character on still ground where it stands; see [move]. */
    private fun standsStill(motion: Vec3f): Boolean {
        val ground = groundBody ?: return false
        return isGrounded && motion.length3() <= MIN_MOTION && !world.isActive(ground)
    }

    /**
     * Attempts the up-forward-down probe that turns a kerb into a step.
     *
     * A swept capsule meets a stair riser as a vertical wall and slides along it, which is why a
     * character without this catches on every kerb in the world. The probe lifts by at most
     * [CharacterConfig.stepHeight], moves what is left of the motion at that height, and looks
     * back down for something walkable to land on.
     *
     * Returns `false` and leaves [position] and the remaining motion untouched if any part of
     * that fails, so the caller can fall back to sliding. Restoring rather than half-applying is
     * the point: a partial step leaves the character floating at riser height.
     */
    private fun tryStepUp(): Boolean {
        if (config.stepHeight <= 0f) return false
        savedPosition.set(position)
        savedRemaining.set(remaining)

        val rise = sweepBy(0f, config.stepHeight, 0f)
        val stepped = rise > MIN_MOTION && stepForwardAndDown()
        if (!stepped) {
            position.set(savedPosition)
            remaining.set(savedRemaining)
        }
        return stepped
    }

    /** The horizontal half of [tryStepUp], then the search for a surface to land on. */
    private fun stepForwardAndDown(): Boolean {
        // Horizontal only: the vertical part of the motion is what the rise just did, and
        // carrying it along would drive the character back into the step it is clearing.
        scratch.set(remaining.x, 0f, remaining.z)
        val requested = scratch.length3()
        if (requested <= MIN_MOTION) return false
        return probeStepLanding(requested)
    }

    /** The forward-and-down half of a step, once there is a horizontal distance worth probing. */
    private fun probeStepLanding(requested: Float): Boolean {
        stepDirection.set(scratch).normalize()

        // Probe further than asked when the request is small. A capsule that has only just passed
        // a step's edge is resting on its own rounded shoulder, and the downward sweep there
        // reports the edge's diagonal normal rather than the step's top face -- so the landing is
        // rejected and a character walking slowly stalls against a step it can plainly climb. A
        // radius forward is where the underside is flat enough to land on.
        val probeDistance = max(requested, activeShape.radius)
        val advanced = sweepBy(
            stepDirection.x * probeDistance,
            0f,
            stepDirection.z * probeDistance,
        )
        if (advanced <= MIN_MOTION || !landOnStep()) return false

        // The extra was for looking, not for moving: give it back, or a slow walk turns into a
        // lurch every time it meets a step.
        val overshoot = advanced - requested
        if (overshoot > 0f) {
            position.x -= stepDirection.x * overshoot
            position.z -= stepDirection.z * overshoot
        }
        return true
    }

    /**
     * Looks below a raised character for something walkable and settles onto it.
     *
     * The reach is the climb plus the step-down distance, so landing lower than the rise counts:
     * that is the far side of a stair, not a failed step.
     */
    private fun landOnStep(): Boolean {
        val reach = config.stepHeight + config.stepDownDistance
        target.set(position)
        target.y -= reach
        val landing = cast()
        if (landing == null || landing.normal.y < config.minWalkableNormalY) return false

        position.y -= reach * landing.fraction
        position.y += config.skinWidth
        remaining.set(0f, 0f, 0f)
        return true
    }

    /**
     * Follows ground the character has just walked off the edge of.
     *
     * Only when it was grounded before the move and is not after: without this, every downhill
     * step is a frame of falling, which stutters the camera and breaks anything that asks whether
     * the character is on the ground. A move that rose off the ground faster than the ground moves
     * is a jump, and is never pulled back down.
     */
    private fun snapDownToGround() {
        if (config.stepDownDistance <= 0f) return
        target.set(position)
        target.y -= config.stepDownDistance
        val hit = cast()
        if (hit != null && hit.normal.y >= config.minWalkableNormalY) {
            position.y -= config.stepDownDistance * hit.fraction
            position.y += config.skinWidth
            isGrounded = true
            lastContact.below(true)
            groundNormal.set(hit.normal)
            groundBody = hit.handle
            val velocity = world.getLinearVelocity(hit.handle)
            groundVelocity.set(velocity.x, velocity.y, velocity.z)
        }
    }

    /**
     * Sweeps [position] by the given offset, stopping at the first contact, and returns how far it
     * actually got.
     */
    private fun sweepBy(x: Float, y: Float, z: Float): Float {
        target.set(position.x + x, position.y + y, position.z + z)
        val hit = cast()
        val distance = sqrt(x * x + y * y + z * z)
        if (hit == null) {
            position.set(target)
            return distance
        }
        val travelled = (distance * hit.fraction - config.skinWidth).coerceAtLeast(0f)
        if (travelled > 0f && distance > 0f) {
            val scale = travelled / distance
            position.set(position.x + x * scale, position.y + y * scale, position.z + z * scale)
        }
        return travelled
    }

    /**
     * Moves the character out of a surface a sweep found it already inside, and reports whether it
     * did.
     *
     * A sweep that starts overlapping something reports it at fraction 0, and sliding cannot undo
     * that: it advances by nothing and holds off by the skin width, which leaves the capsule inside.
     * On a zero-thickness triangle the deepest-penetration normal can also flip between sweeps, so
     * the character rocks in place with its motion removed -- held up, never grounded, for good
     * (#1030). So a real overlap is resolved in one push along the contact normal, by its depth and
     * the skin width, whichever way that normal faces the motion.
     *
     * A resting contact, no deeper than the skin width, is left to [slideAlong] as before, so this
     * never replaces the blocking a contact in the way provides. The push is not swept: it is
     * bounded by the capsule's own size (see [overlapDepth]), and the sweep that follows starts
     * from where it ends.
     *
     * Nor may it cross static ground: it stops short of any it would reach (see [clearPushDistance]).
     * Pushed through a heightfield, a capsule ended under the terrain, which is solid only from
     * above, and stayed there (#1209). With no room at all, it isn't pushed.
     */
    private fun depenetrate(hit: ShapeCastHit): Boolean {
        val depth = if (hit.fraction <= 0f) overlapDepth(hit) else 0f
        if (depth <= config.skinWidth) return false
        pushDirection.set(hit.normal).normalize()
        val push = world.clearPushDistance(
            position,
            pushDirection,
            depth + config.skinWidth,
            hit.handle,
            halfExtentAlong(pushDirection) + config.skinWidth,
            staticLayer,
            body,
        )
        val pushed = push > config.skinWidth
        if (pushed) {
            position.set(
                position.x + pushDirection.x * push,
                position.y + pushDirection.y * push,
                position.z + pushDirection.z * push,
            )
        }
        return pushed
    }

    /** Half the capsule's extent along a unit [direction]: the radius plus the cylinder's projection. */
    private fun halfExtentAlong(direction: Vec3f): Float = activeShape.halfHeight * abs(direction.y) + activeShape.radius

    /**
     * How far [hit] reaches into the capsule along its normal, or zero when it is not inside it.
     *
     * For a sweep that starts overlapping, [ShapeCastHit.point] is the struck surface's point
     * deepest inside the capsule, so the capsule clears the surface once its trailing side, against
     * the normal, has moved past that point. A point beyond the capsule's whole extent along the
     * normal is not inside it at all, and that is also the cap on the push: never more than the
     * capsule's own size.
     */
    private fun overlapDepth(hit: ShapeCastHit): Float {
        val normal = hit.normal
        val point = hit.point
        val length = normal.length3()
        val towardPoint = (point.x - position.x) * normal.x +
            (point.y - position.y) * normal.y +
            (point.z - position.z) * normal.z
        val reach = towardPoint / length
        // Half the capsule's extent along the normal: the radius, plus the cylinder's projection.
        val halfExtent = activeShape.halfHeight * abs(normal.y) / length + activeShape.radius
        val depth = reach + halfExtent
        return if (depth <= 2f * halfExtent) depth else 0f
    }

    /** Advances to a contact at [fraction] and turns what is left of the motion along [normal]. */
    private fun slideAlong(normal: Vec3f, fraction: Float) {
        // Advance to the contact, then hold off the surface by the skin width: a sweep that
        // starts exactly touching reports a zero-distance hit and the character never moves
        // again.
        scratch.set(remaining).scale(fraction)
        position.add(scratch)
        scratch.set(normal).scale(config.skinWidth)
        position.add(scratch)

        remaining.scale(1f - fraction)
        // Project what is left onto the contact plane. Only the component going INTO the surface
        // is removed; a normal the motion is already moving away from must not add anything back.
        val into = remaining.dot(normal)
        if (into < 0f) {
            scratch.set(normal).scale(into)
            remaining.sub(scratch)
        }
    }

    /**
     * Looks straight down for something to stand on.
     *
     * A separate probe rather than a flag set during [move], because standing still on a slope is
     * as much a ground state as walking into it, and a character that only learns about the floor
     * by colliding with it does not know it is grounded until it falls.
     *
     * Finding ground also settles onto it, unless [ascending]. The probe reaches further than a
     * character falls in one step, so it reports ground from up to its own length above the
     * surface -- and since being grounded is exactly what stops a caller accumulating gravity, a
     * character that is never pulled the rest of the way down hovers there for good. Ascending is
     * the exception: a jump is still within the probe's reach for its first frames, and settling
     * onto ground it has not left yet would cancel it.
     */
    private fun updateGroundState(ascending: Boolean, risingSpeed: Float, mayDepenetrate: Boolean) {
        var hit = probeGround()
        // Found inside the ground rather than above it -- spawned there, or handed no motion to
        // sweep. Out first, or the overlap reads as standing and a still character never moves
        // again; then the probe runs from clear space.
        if (mayDepenetrate && hit != null && depenetrate(hit)) hit = probeGround()
        lastContact.below(hit != null)
        val velocity = hit?.let { world.getLinearVelocity(it.handle) }
        // Rising faster than the ground is leaving it -- a jump, not a ride on a lift. The probe
        // still reaches the floor for the first steps of a jump, and calling that grounded would
        // let the next step snap the character back down.
        leftGround = ascending && risingSpeed > (velocity?.y ?: 0f) + LEAVE_GROUND_SPEED
        val walkable = hit != null && !leftGround && isSupportedBy(hit)
        isGrounded = walkable
        if (hit != null && velocity != null && walkable) {
            groundNormal.set(supportNormal)
            groundBody = hit.handle
            groundVelocity.set(velocity.x, velocity.y, velocity.z)
            if (!ascending) {
                position.y -= config.groundProbeDistance * hit.fraction
                position.y += config.skinWidth
            }
        } else {
            groundNormal.set(0f, 1f, 0f)
            groundBody = null
            groundVelocity.set(0f, 0f, 0f)
        }
    }

    /** Sweeps straight down by the probe distance, without moving. */
    private fun probeGround(): ShapeCastHit? {
        target.set(position)
        target.y -= config.groundProbeDistance
        return cast()
    }

    /**
     * Whether the ground probe's [hit] holds the character up, leaving the normal it stands on in
     * [supportNormal].
     *
     * Walkable ground does on its own. A face too steep to stand on does only when the character is
     * wedged against a second steep face leaning the other way -- the bottom of a V -- and the two
     * together push up at least as steeply as walkable ground would. One probe sees only one of
     * them, and without this a capsule resting on both sides of a gully is blocked by each, never
     * grounded, and cannot jump out (#1030).
     */
    private fun isSupportedBy(hit: ShapeCastHit): Boolean {
        supportNormal.set(hit.normal)
        if (hit.normal.y >= config.minWalkableNormalY) return true
        steepNormal.set(hit.normal).normalize()
        return isWedgedAgainstSteepNormal()
    }

    /**
     * Looks downhill along the steep face in [steepNormal] for the face on the other side of a V.
     *
     * Downhill is gravity with the part into the face removed: the way the character would slide.
     * A second probe of the same reach along it finds the other face only when the character is
     * already resting against it, so a lone steep slope, where it would slide on, never counts.
     * One extra sweep, and only while the probe finds ground too steep to stand on.
     */
    private fun isWedgedAgainstSteepNormal(): Boolean {
        val upright = steepNormal.y
        // |downhill| before normalizing: for a unit normal, the horizontal share of it.
        val downhill = sqrt(1f - upright * upright)
        val other = if (upright > 0f && downhill > MIN_MOTION) {
            val reach = config.groundProbeDistance / downhill
            target.set(
                position.x + steepNormal.x * upright * reach,
                position.y - downhill * config.groundProbeDistance,
                position.z + steepNormal.z * upright * reach,
            )
            cast()
        } else {
            null
        }
        return other != null && leansAgainstSteepNormal(other.normal)
    }

    /** Whether [other] leans the opposite way to [steepNormal] and holds the character up with it. */
    private fun leansAgainstSteepNormal(other: Vec3f): Boolean {
        supportNormal.set(other).normalize()
        val opposing = supportNormal.y > 0f &&
            steepNormal.x * supportNormal.x + steepNormal.z * supportNormal.z < 0f
        if (!opposing) return false
        supportNormal.add(steepNormal).normalize()
        return supportNormal.y >= config.minWalkableNormalY
    }

    private companion object {
        /** Below this a move is not worth a sweep; it is also what stops the loop on a wedge. */
        const val MIN_MOTION = 1e-5f

        /**
         * The step [move] assumes when it is not told one.
         *
         * Only the inner body reads it -- a controller without one ignores `deltaTime` entirely,
         * which is why this has a default rather than forcing every existing caller to pass a
         * value it would not use. A caller on a fixed step should pass its own.
         */
        const val DEFAULT_SYNC_DELTA = 1f / 60f

        /** Rising this much faster than the ground, in m/s, counts as leaving it. */
        const val LEAVE_GROUND_SPEED = 0.01f

        /** The direction [groundHeightBelow] looks in. Read only, never written. */
        val DOWN = Vec3f(0f, -1f, 0f)
    }
}
