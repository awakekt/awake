/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.schema.PropertyRange
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.BodyHandle
import com.awakekt.awake.physics.CapsuleShape
import com.awakekt.awake.physics.CollisionLayer
import com.awakekt.awake.physics.CollisionLayers
import com.awakekt.awake.physics.character.CharacterContact
import com.awakekt.awake.scene.binding.RegisteredBinding
import com.awakekt.awake.scene.binding.SceneComponentBinding
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.SceneResolutionContext
import com.awakekt.awake.scene.core.motion.GroundContact
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.document.SceneComponent
import com.awakekt.awake.scene.document.SceneValidationIssue
import com.awakekt.awake.scene.physics.character.CharacterConfig
import com.awakekt.awake.scene.physics.character.KinematicCharacterController
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

/**
 * A character that walks and falls through physics instead of through walls, as authored in a scene.
 *
 * Its body is an upright capsule of [radius] around a cylinder of `2 * halfHeight`. It climbs steps
 * up to [stepHeight] and walks up slopes to [slopeLimit] radians. It jumps at [jumpSpeed] units per
 * second, and a [jumpSpeed] of 0 means it can't jump. [gravity] is its downward acceleration.
 *
 * @property radius The radius of the character's upright capsule shape.
 * @property halfHeight Half the height of the cylindrical section of the capsule.
 * @property stepHeight Maximum vertical height the character can climb as a step.
 * @property slopeLimit Maximum slope angle in radians the character can walk up.
 * @property jumpSpeed Upward impulse speed applied when jumping.
 * @property gravity Downward gravitational acceleration acting on the character.
 * @property repeatJumpWhileHeld Whether a held jump hops again after each landing instead of needing a release
 *   between jumps. False by default.
 */
@Serializable
@SerialName("character_controller")
data class SceneCharacterController(
    @PropertyRange(min = 0.0, exclusiveMin = true) val radius: Float = DEFAULT_RADIUS,
    @PropertyRange(min = 0.0, exclusiveMin = true) val halfHeight: Float = DEFAULT_HALF_HEIGHT,
    @PropertyRange(min = 0.0) val stepHeight: Float = DEFAULTS.stepHeight,
    val slopeLimit: Float = DEFAULTS.slopeLimitRadians,
    @PropertyRange(min = 0.0) val jumpSpeed: Float = 0f,
    val gravity: Float = DEFAULT_GRAVITY,
    val repeatJumpWhileHeld: Boolean = false,
) : SceneComponent {
    /** [SceneCharacterController] before [repeatJumpWhileHeld]: hidden for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        radius: Float = DEFAULT_RADIUS,
        halfHeight: Float = DEFAULT_HALF_HEIGHT,
        stepHeight: Float = DEFAULTS.stepHeight,
        slopeLimit: Float = DEFAULTS.slopeLimitRadians,
        jumpSpeed: Float = 0f,
        gravity: Float = DEFAULT_GRAVITY,
    ) : this(radius, halfHeight, stepHeight, slopeLimit, jumpSpeed, gravity, repeatJumpWhileHeld = false)

    /** [copy] before [repeatJumpWhileHeld]: hidden for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        radius: Float = this.radius,
        halfHeight: Float = this.halfHeight,
        stepHeight: Float = this.stepHeight,
        slopeLimit: Float = this.slopeLimit,
        jumpSpeed: Float = this.jumpSpeed,
        gravity: Float = this.gravity,
    ): SceneCharacterController = copy(
        radius = radius,
        halfHeight = halfHeight,
        stepHeight = stepHeight,
        slopeLimit = slopeLimit,
        jumpSpeed = jumpSpeed,
        gravity = gravity,
        repeatJumpWhileHeld = this.repeatJumpWhileHeld,
    )

    override fun validate(path: String): List<SceneValidationIssue> = buildList {
        if (radius <= 0f || halfHeight <= 0f) {
            add(SceneValidationIssue(path, "character_controller.radius and halfHeight must be greater than 0"))
        }
        if (stepHeight < 0f) add(SceneValidationIssue(path, "character_controller.stepHeight must not be negative"))
        if (jumpSpeed < 0f) add(SceneValidationIssue(path, "character_controller.jumpSpeed must not be negative"))
    }
}

/**
 * The live character. [CharacterControllerSystem] builds its [KinematicCharacterController] on the
 * first update, once a physics world exists.
 *
 * @property config Character kinematic configuration including collision shape and slope limits.
 * @property jumpSpeed Upward impulse velocity applied during jumps.
 * @property gravity Downward gravitational acceleration acting on this character.
 */
class CharacterController(
    val config: CharacterConfig,
    var jumpSpeed: Float,
    var gravity: Float,
) {
    internal var controller: KinematicCharacterController? = null
        set(value) {
            field = value
            value?.freeHalfHeight = freeHalfHeight
            value?.freeCollidesWithMoving = freeCollidesWithMoving
            value?.staticLayer = staticLayer
        }

    /**
     * How fast it rises (positive) or falls, in world units per second, from a jump and gravity; zero
     * while it stands. Run-time state, readable so servers and rollback/replay code can record it with
     * a step and hand it back to [rewind].
     */
    var verticalVelocity: Float = 0f
        internal set

    /**
     * Whether [com.awakekt.awake.scene.controls.movement.MovementControl.jump] was held on the
     * previous step: [CharacterControllerSystem] requires a release before launching another
     * grounded jump, so holding jump through touchdown lands cleanly instead of pogo-hopping,
     * unless [repeatJumpWhileHeld] is set.
     *
     * Exposed as run-time state (like [motionMode] and [steppedYaw], not saved with the scene) so
     * authoritative servers and rollback/replay code can snapshot, restore, or preserve held-jump
     * state across missing-input ticks and bunched input edges without client/server desync.
     */
    var jumpWasHeld: Boolean = false

    /**
     * Whether a held jump hops again after each landing, as some games bind holding the jump key,
     * instead of needing a release between jumps. False by default. A held jump launches again only
     * once the character has spent a whole step standing on the ground ([wasStanding]), so
     * [GroundContact.grounded] reads true for at least two steps and a land clip plays between hops.
     * Mapped from [SceneCharacterController.repeatJumpWhileHeld].
     */
    var repeatJumpWhileHeld: Boolean = false

    /**
     * Whether it was standing on the ground when its previous step began, so it stood through that
     * whole step. Never after a [CharacterMotionMode.Free] step. With [repeatJumpWhileHeld], a held
     * jump launches again only when this is true. Run-time state like [jumpWasHeld], public so
     * servers and rollback/replay code can snapshot and restore it.
     */
    var wasStanding: Boolean = false

    /** Whether a jump still held from the last step launches again: [repeatJumpWhileHeld] and [wasStanding]. */
    internal val hopsAgainWhileHeld: Boolean get() = repeatJumpWhileHeld && wasStanding

    /**
     * How it moves: [CharacterMotionMode.Grounded], walking, or [CharacterMotionMode.Free], moved
     * by a world velocity with gravity and ground off and collision on. Switched at run time, not
     * saved with the scene.
     *
     * Switching either way drops the fall speed, so nothing carried from one mode moves the other.
     * Entering free motion leaves the ground at once; returning to walking finds the ground again on
     * the next step, falling onto it from wherever the character is.
     */
    var motionMode: CharacterMotionMode = CharacterMotionMode.Grounded
        set(value) {
            if (value != field) verticalVelocity = 0f
            field = value
        }

    /**
     * The lowest height, in world units, free motion moves the character's centre to. A step that
     * would end below it asks for no more than reaching it, and a character below it is moved up,
     * swept like any other move so the clamp never pushes it into something. Unbounded by default;
     * ignored while [motionMode] is [CharacterMotionMode.Grounded]. When above [freeMaxY], [freeMaxY] wins.
     */
    var freeMinY: Float = Float.NEGATIVE_INFINITY

    /** The highest height free motion moves the character's centre to; see [freeMinY]. Unbounded by default. */
    var freeMaxY: Float = Float.POSITIVE_INFINITY

    /**
     * The cylinder half-height of a shorter capsule to fly with in [CharacterMotionMode.Free], or null
     * to keep the walking one. A flyer then fits under arches and low overhangs the walking capsule
     * catches on. Only the height changes, and the feet stay put: entering free motion shrinks it, and
     * walking again grows it back once there is headroom, so a flyer that lands under an arch
     * straightens once it walks out from under it. Must be positive and shorter than the capsule's
     * half-height. Run-time state, like [motionMode]: not saved with the scene.
     */
    var freeHalfHeight: Float? = null
        set(value) {
            value?.let {
                require(it > 0f && it < config.shape.halfHeight) {
                    "freeHalfHeight must be positive and shorter than the half-height (${config.shape.halfHeight}): $it"
                }
            }
            field = value
            controller?.freeHalfHeight = value
        }

    /**
     * Whether free motion collides with moving bodies, such as other characters' own bodies, crates and
     * moving platforms, as well as static geometry. True by default. False flies through everything that
     * moves while walls, floors, ceilings and terrain still stop it. That is every moving body, not only
     * characters: physics queries filter by one layer, not a set. Walking is unaffected. Run-time state.
     */
    var freeCollidesWithMoving: Boolean = true
        set(value) {
            field = value
            controller?.freeCollidesWithMoving = value
        }

    /**
     * The layer its rays look for static ground on: the guard that keeps a push out of an overlap
     * from crossing the ground, the lift out from under terrain, and [groundHeightBelow].
     * [CollisionLayers.World], where static bodies go by default; a game with its static geometry on
     * a layer of its own sets that here. Null looks at every layer, moving bodies included, always
     * skipping its own body. Run-time state.
     */
    var staticLayer: CollisionLayer? = CollisionLayers.World
        set(value) {
            field = value
            controller?.staticLayer = value
        }

    /** Whether it is the shorter free capsule right now; see [freeHalfHeight]. */
    val isFreeShape: Boolean get() = controller?.isFreeShape ?: false

    /**
     * The height of the first static surface straight below it, such as terrain, a floor or a rooftop,
     * or null when there is none within [maxDistance] of its feet, or before its first step. Only
     * [staticLayer], so other characters and crates under it are passed through. One ray per call.
     */
    fun groundHeightBelow(maxDistance: Float): Float? = controller?.groundHeightBelow(maxDistance)

    // The last two stepped poses, which CharacterControllerSystem blends between rendered frames.
    private val pose = SteppedPose()

    /**
     * The yaw, in radians about +Y with 0 facing +Z, its last step left it facing: the stepped value the
     * frames blend toward, not the blended `Transform.rotation.y` a frame shows. Once set, the yaw it was
     * asked to face until the next step faces it. 0 before its first step.
     *
     * Setting it faces the character that way on its next step: [CharacterControllerSystem] turns its
     * transform at the start of that step, records the yaw and blends to it between frames like a walking
     * turn. This is how game code faces a [CharacterMotionMode.Free] character, which nothing else turns:
     * a flight model sets it each step from a fixed system planned before the controller, so the step that
     * runs next is the one that uses it. While [CharacterMotionMode.Grounded], the turn toward the intent
     * starts from it. Must be finite. Run-time state, not saved with the scene.
     */
    var steppedYaw: Float
        get() = pose.yaw
        set(value) {
            require(value.isFinite()) { "steppedYaw must be finite: $value" }
            pose.yaw = value
        }

    /**
     * The pitch, in radians about +X (`Transform.rotation.x`), its last step left it at, or the pitch it
     * was asked for until the next step: [steppedYaw]'s counterpart for a character game code pitches, such
     * as a flyer climbing and diving. 0 until game code first sets it.
     *
     * Nothing writes a character's pitch until game code sets this. From then on [CharacterControllerSystem]
     * applies it at the start of the next step, records it each step and blends it between frames the
     * short way, so a walking character that was never pitched keeps whatever pitch its transform has.
     * Must be finite. Run-time state, not saved with the scene.
     */
    var steppedPitch: Float
        get() = pose.pitch
        set(value) {
            require(value.isFinite()) { "steppedPitch must be finite: $value" }
            pose.pitch = value
        }

    /**
     * Whether a [CharacterMotionMode.Free] character turns toward its intent's horizontal direction
     * (`moveX`, `moveZ`) by [com.awakekt.awake.scene.controls.movement.MovementControl.turnSpeed], as a
     * walking one does, so a free mover faces where it goes without game code. False by default: free
     * motion turns only by [steppedYaw]. A [steppedYaw] set for the same step is where the turn starts.
     * Run-time state, not saved with the scene.
     */
    var freeFacesIntent: Boolean = false

    /** Whether it stood on walkable ground after its last move. Never while [motionMode] is free. */
    val isGrounded: Boolean
        get() = motionMode == CharacterMotionMode.Grounded && controller?.isGrounded ?: false

    /**
     * What its last step ran into: whether it was stopped, the contact normal as the sweep met it,
     * before any slide, and whether anything lay just below it. A free-moving character reads this
     * to bounce, damp or find the floor without becoming grounded. Null until the first step.
     */
    val lastContact: CharacterContact? get() = controller?.lastContact

    /**
     * The character's own body in the physics world, when its config gives it one
     * ([CharacterConfig.innerBody]) and the controller is built; null otherwise. A query that must
     * not find the character itself, such as a ray to the label over its head, leaves it out.
     */
    val body: BodyHandle? get() = controller?.body

    /**
     * Puts the character at [position] at once, without sweeping through what lies between, and stops
     * its fall: a respawn or a teleport, not movement. Writes [transform] too, so the scene shows it
     * there before the next step.
     */
    fun teleport(transform: Transform, position: Vec3f) {
        controller?.teleport(position)
        transform.position.set(position)
        verticalVelocity = 0f
        // No blend from where it was: a respawn shows at once.
        pose.jumpTo(position)
    }

    /**
     * Puts the character back where an earlier step left it, for a server or rollback code replaying
     * inputs from that step: at [position] at once, as [teleport] does, but standing if there is ground
     * under it there, and rising or falling at the [verticalVelocity] it had. After a [teleport] its
     * next step starts off the ground and at rest, so a jump pressed on that step is spent without a
     * jump, and a rise or fall starts over.
     *
     * [jumpWasHeld] and [wasStanding] are left as they are: the caller puts them back with the rest of
     * that step's state. Costs one sweep down.
     */
    fun rewind(transform: Transform, position: Vec3f, verticalVelocity: Float) {
        controller?.teleport(position, findGround = true)
        transform.position.set(position)
        this.verticalVelocity = verticalVelocity
        pose.jumpTo(position)
    }

    /**
     * Puts back the yaw and pitch a frame's blend left in [transform], unless something else has turned it
     * since, then faces it the [steppedYaw] and [steppedPitch] game code asked for, if any.
     */
    internal fun restoreSteppedYaw(transform: Transform) = pose.restore(transform)

    /** Keeps the pose a step left in [transform] as the newest of the two the frames blend between. */
    internal fun record(transform: Transform) = pose.record(transform)

    /** Shows the pose [alpha] of the way between steps; see [SteppedPose.blendInto]. */
    internal fun blendInto(transform: Transform, alpha: Float) = pose.blendInto(transform, alpha)
}

/** Bi-directional binding connecting [CharacterController] with its serializable [SceneCharacterController] schema. */
@RegisteredBinding
object CharacterControllerBinding : SceneComponentBinding<CharacterController, SceneCharacterController> {
    override val componentClass: KClass<CharacterController> = CharacterController::class
    override val schemaClass: KClass<SceneCharacterController> = SceneCharacterController::class
    override val serializer = SceneCharacterController.serializer()

    override fun attachTyped(
        world: World,
        entity: Entity,
        component: SceneCharacterController,
        context: SceneResolutionContext,
    ) {
        val config = CharacterConfig(
            shape = CapsuleShape(halfHeight = component.halfHeight, radius = component.radius),
            slopeLimitRadians = component.slopeLimit,
            stepHeight = component.stepHeight,
            stepDownDistance = component.stepHeight,
        )
        world.add(
            entity,
            CharacterController(config, component.jumpSpeed, component.gravity).apply {
                repeatJumpWhileHeld = component.repeatJumpWhileHeld
            },
        )
        world.add(entity, GroundContact())
    }

    override fun export(world: World, entity: Entity, component: CharacterController) = SceneCharacterController(
        radius = component.config.shape.radius,
        halfHeight = component.config.shape.halfHeight,
        stepHeight = component.config.stepHeight,
        slopeLimit = component.config.slopeLimitRadians,
        jumpSpeed = component.jumpSpeed,
        gravity = component.gravity,
        repeatJumpWhileHeld = component.repeatJumpWhileHeld,
    )
}

/**
 * Registers `character_controller` for loading and saving.
 *
 * @return This registry instance for chaining.
 */
fun SceneComponentRegistry.registerCharacter(): SceneComponentRegistry = register(CharacterSceneComponents)

private const val DEFAULT_RADIUS = 0.5f
private const val DEFAULT_HALF_HEIGHT = 0.5f
private const val DEFAULT_GRAVITY = -9.81f
private val DEFAULTS = CharacterConfig(CapsuleShape(DEFAULT_HALF_HEIGHT, DEFAULT_RADIUS))
