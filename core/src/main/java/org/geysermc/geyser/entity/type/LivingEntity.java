/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.entity.type;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import net.kyori.adventure.text.Component;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.MobArmorEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.entity.attribute.GeyserAttributeType;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.living.animal.HappyGhastEntity;
import org.geysermc.geyser.entity.vehicle.ClientVehicle;
import org.geysermc.geyser.entity.vehicle.HappyGhastVehicleComponent;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.level.EffectType;
import org.geysermc.geyser.scoreboard.Team;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.tags.ItemTag;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.geyser.util.AttributeUtils;
import org.geysermc.geyser.util.EntityUtils;
import org.geysermc.geyser.util.InteractionResult;
import org.geysermc.geyser.util.MathUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.EquipmentSlot;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.Attribute;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.AttributeType;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.Pose;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.FloatEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Equippable;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.ColorParticleData;
import org.geysermc.mcprotocollib.protocol.data.game.level.particle.Particle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;

@Getter
@Setter
public class LivingEntity extends Entity implements Tickable {
    protected EnumMap<EquipmentSlot, GeyserItemStack> equipment = new EnumMap<>(EquipmentSlot.class);

    @Getter(value = AccessLevel.NONE)
    protected float health = 1f; // The default value in Java Edition before any entity metadata is sent
    @Getter(value = AccessLevel.NONE)
    protected float maxHealth = 20f; // The value Java Edition defaults to if no attribute is given

    /**
     * A convenience variable for if the entity has reached the maximum frozen ticks and should be shaking
     */
    private boolean isMaxFrozenState = false;

    /**
     * The scale sent through the Java attributes packet
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    protected float attributeScale;

    private Vector3f lerpPosition;
    private int lerpSteps;
    protected boolean dirtyYaw, dirtyHeadYaw, dirtyPitch;

    // Movement interpolation is timed from the arrival of each Java update instead of the session
    // tick, so the tick phase never delays the first step. Java updates most living entities every
    // two or three server ticks; the delta is spread evenly over the measured interval. Arrivals
    // and the scheduled steps both run on the session event loop, which is also the packet handler
    // executor of the Java connection. The entity monitor guards the lerp state all the same, in
    // case a move comes from another thread.
    private static final int MAX_LERP_STEPS = 3;
    private int lerpGeneration;
    private ScheduledFuture<?> lerpFuture;
    // Where the lerp last put the entity. Any other move (a direct server move, Geyser's vehicle
    // simulation, a client predicted position) leaves the position elsewhere and ends the lerp.
    private Vector3f lerpLastPosition;
    private long lastMoveNanos;
    private float measuredIntervalMs;
    private float stepIntervalMs;

    public LivingEntity(EntitySpawnContext context) {
        super(context);
        this.lerpPosition = position;
    }

    public GeyserItemStack getItemInSlot(EquipmentSlot slot) {
        GeyserItemStack stack = equipment.get(slot);
        if (stack == null) {
            return GeyserItemStack.EMPTY;
        }
        return stack;
    }

    public GeyserItemStack getMainHandItem() {
        return getItemInSlot(EquipmentSlot.MAIN_HAND);
    }

    public GeyserItemStack getOffHandItem() {
        return getItemInSlot(EquipmentSlot.OFF_HAND);
    }

    public boolean isHolding(Item item) {
        return getMainHandItem().is(item) || getOffHandItem().is(item);
    }

    public void setHelmet(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.HELMET, stack);
    }

    public void setChestplate(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.CHESTPLATE, stack);
    }

    public void setLeggings(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.LEGGINGS, stack);
    }

    public void setBoots(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.BOOTS, stack);
    }

    public void setBody(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.BODY, stack);
    }

    public void setSaddle(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.SADDLE, stack);

        boolean saddled = false;
        if (!stack.isEmpty()) {
            Equippable equippable = stack.getComponent(DataComponentTypes.EQUIPPABLE);
            saddled = equippable != null && equippable.slot() == EquipmentSlot.SADDLE;
        }

        updateSaddled(saddled);
    }

    public void setHand(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.MAIN_HAND, stack);
    }

    public void setOffhand(GeyserItemStack stack) {
        this.equipment.put(EquipmentSlot.OFF_HAND, stack);
    }

    protected void updateSaddled(boolean saddled) {
        setFlag(EntityFlag.SADDLED, saddled);
        updateBedrockMetadata();

        // Update the interactive tag, if necessary
        Entity mouseoverEntity = session.getMouseoverEntity();
        if (mouseoverEntity != null && mouseoverEntity.getEntityId() == entityId) {
            mouseoverEntity.updateInteractiveTag();
        }
    }

    public void switchHands() {
        GeyserItemStack offhand = this.equipment.get(EquipmentSlot.OFF_HAND);
        this.equipment.put(EquipmentSlot.OFF_HAND, this.equipment.get(EquipmentSlot.MAIN_HAND));
        this.equipment.put(EquipmentSlot.MAIN_HAND, offhand);
    }

    @Override
    protected void initializeMetadata() {
        // Initialize here so overriding classes don't have 0 values
        this.scale = 1f;
        this.attributeScale = 1f;
        super.initializeMetadata();
        // Matches Bedrock behavior; is always set to this
        metadata.put(EntityDataTypes.STRUCTURAL_INTEGRITY, 1);
    }

    @Override
    public void updateNametag(@Nullable Team team) {
        // Java applies the team visibility rule first, and only hides the name tag for passengers when there is no team
        // if name not visible, don't mark it as visible
        updateNametag(team, team != null ? team.isVisibleFor(session.getPlayerEntity().getUsername()) : passengers.isEmpty());
    }

    @Override
    public void setPassengers(List<Entity> passengers) {
        super.setPassengers(passengers);
        updateNametag(session.getWorldCache().getScoreboard().getTeamFor(teamIdentifier()));
        // The player mounting may hand this vehicle to the session
        cancelLerpIfMovedBySession();
    }

    @Override
    public void stopRiding(Entity previousVehicle) {
        super.stopRiding(previousVehicle);
        // Leaving the vehicle this one rode may hand it to the session, which resyncs its position
        cancelLerpIfMovedBySession();
    }

    @Override
    public void setCustomName(EntityMetadata<Optional<Component>, ?> entityMetadata) {
        // Update custom name, but reset the nametag when there are passengers and no team, or when this is the spectated
        // entity (its name shouldn't float in the spectator's own first-person view)
        super.setCustomName(entityMetadata);
        if ((passengersHideNametag() && !passengers.isEmpty() && session.getWorldCache().getScoreboard().getTeamFor(teamIdentifier()) == null)
            || this == session.getSpectatedEntity()) {
            setNametag("", false);
        }
    }

    /**
     * @return whether Java hides the name tag of this entity when it has passengers and no team
     */
    protected boolean passengersHideNametag() {
        return true;
    }

    public void setLivingEntityFlags(ByteEntityMetadata entityMetadata) {
        byte xd = entityMetadata.getPrimitiveValue();

        boolean isUsingItem = (xd & 0x01) == 0x01;
        boolean isUsingOffhand = (xd & 0x02) == 0x02;

        boolean isUsingShield = hasShield(isUsingOffhand);
        boolean isUsingEnderEye = hasEnderEye(isUsingOffhand);
        boolean isChargedProjectilesItem = hasChargedProjectiles();

        // We can't check for shield since the player is sneaking and not actually using it on their side.
        // For ender eye, it's not consider a consumable item on bedrock, so the player never sends release item use so USING_ITEM flags are always true
        // until you switch item, therefore we ignore it. Resolve https://github.com/GeyserMC/Geyser/issues/6316
        // For charged projectiles items (like crossbows), Java is okay with the player continuing using a charged crossbow, but Bedrock is not.

        setFlag(EntityFlag.USING_ITEM, isUsingItem && !isUsingShield && !isUsingEnderEye && !isChargedProjectilesItem);
        // Override the blocking
        setFlag(EntityFlag.BLOCKING, isUsingItem && isUsingShield);

        // Riptide spin attack
        setSpinAttack((xd & 0x04) == 0x04);

        // OptionalPack usage
        setFlag(EntityFlag.EMERGING, isUsingItem && isUsingOffhand);
    }

    protected void setSpinAttack(boolean value) {
        setFlag(EntityFlag.DAMAGE_NEARBY_MOBS, value);
    }

    public void setHealth(FloatEntityMetadata entityMetadata) {
        // The server can send health value early, causing health to be larger than maxHealth, which can freaks out Bedrock client
        // in some weird way, eg: https://github.com/GeyserMC/Geyser/issues/5918 or it could be intentional....  Either way
        // we do this to account for it, since currently it seems like Java client doesn't care while Bedrock does.
        this.health = Math.max(0, entityMetadata.getPrimitiveValue());
        if (this.health > this.maxHealth) {
            this.maxHealth = this.health;
        }

        AttributeData healthData = createHealthAttribute();
        UpdateAttributesPacket attributesPacket = new UpdateAttributesPacket();
        attributesPacket.setRuntimeEntityId(geyserId);
        attributesPacket.setAttributes(Collections.singletonList(healthData));
        session.sendUpstreamPacket(attributesPacket);
    }

    // TODO: support all particle types
    public void setParticles(ObjectEntityMetadata<List<Particle>> entityMetadata) {
        List<Particle> particles = entityMetadata.getValue();

        int count = 0;
        long visibleEffects = 0L;
        for (Particle particle : particles) {
            EffectType effectType = null;

            // Some particles are unique types on java, so we have to map them manually
            switch (particle.getType()) {
                case ENTITY_EFFECT -> effectType = EffectType.fromColor(((ColorParticleData) particle.getData()).getColor());
                case INFESTED -> effectType = EffectType.INFESTED;
                case ITEM_SLIME -> effectType = EffectType.OOZING;
                case ITEM_COBWEB -> effectType = EffectType.WEAVING;
                case SMALL_GUST -> effectType = EffectType.WIND_CHARGED;
                case TRIAL_OMEN -> effectType = EffectType.TRIAL_OMEN;
                case RAID_OMEN -> effectType = EffectType.RAID_OMEN;
            }

            // If we couldn't map it, skip it
            if (effectType == null) {
                GeyserImpl.getInstance().getLogger().debug("Could not map particle " + particle.getType() + " to an effect for entity " + this.entityId);
                continue;
            }

            int bedrockEffectId = effectType.getBedrockId();
            int ambient = 0; // We don't get this passed from java so assume false. BDS does the same.
            int effectBits = (bedrockEffectId & 0x3F) << 1 | ambient;

            // Add the new effect to the bitfield, not sure why they are 7 not 8 but Mojank I guess
            visibleEffects = (visibleEffects << 7) | effectBits;

            count++;

            // Bedrock only supports showing 8 effects at a time
            if (count >= 8) {
                break;
            }
        }

        // If we got particles but none could be mapped to an effect, don't update
        // Not sure if this is the correct behavior, but seems reasonable
        if (count == 0 && !particles.isEmpty()) {
            return;
        }

        metadata.put(EntityDataTypes.VISIBLE_MOB_EFFECTS, visibleEffects);
    }

    public @Nullable Vector3i setBedPosition(EntityMetadata<Optional<Vector3i>, ?> entityMetadata) {
        Optional<Vector3i> optionalPos = entityMetadata.getValue();
        if (optionalPos.isPresent()) {
            Vector3i bedPosition = optionalPos.get();
            metadata.put(EntityDataTypes.BED_POSITION, bedPosition);
            // Required to sync position of entity to bed
            // 1.21.11 MojMap see LivingEntity#setPosToBed
            this.setPosition(bedPosition.toFloat().add(0.5, 0.6875, 0.5));
            return bedPosition;
        } else {
            return null;
        }
    }

    protected boolean hasEnderEye(boolean offhand) {
        if (offhand) {
            return getOffHandItem().is(Items.ENDER_EYE);
        } else {
            return getMainHandItem().is(Items.ENDER_EYE);
        }
    }

    protected boolean hasShield(boolean offhand) {
        if (offhand) {
            return getOffHandItem().is(Items.SHIELD);
        } else {
            return getMainHandItem().is(Items.SHIELD);
        }
    }

    protected boolean hasChargedProjectiles() {
        List<ItemStack> chargedProjectiles = getMainHandItem().getComponent(DataComponentTypes.CHARGED_PROJECTILES);
        return chargedProjectiles != null && !chargedProjectiles.isEmpty();
    }

    @Override
    protected boolean isShaking() {
        return isMaxFrozenState;
    }

    @Override
    protected void setDimensionsFromPose(Pose pose) {
        if (pose == Pose.SLEEPING) {
            setBoundingBoxWidth(0.2f);
            setBoundingBoxHeight(0.2f);
        } else {
            super.setDimensionsFromPose(pose);
        }
    }

    @Override
    public float setFreezing(IntEntityMetadata entityMetadata) {
        float freezingPercentage = super.setFreezing(entityMetadata);
        this.isMaxFrozenState = freezingPercentage >= 1.0f;
        setFlag(EntityFlag.SHAKING, isShaking());
        return freezingPercentage;
    }

    protected void setAttributeScale(float scale) {
        this.attributeScale = MathUtils.clamp(scale, GeyserAttributeType.SCALE.getMinimum(), GeyserAttributeType.SCALE.getMaximum());
        applyScale();
    }

    @Override
    protected void applyScale() {
        // Take any adjustments Bedrock requires, and compute it alongside the attribute's additional changes
        this.metadata.put(EntityDataTypes.SCALE, scale * attributeScale);
    }

    /**
     * @return a Bedrock health attribute constructed from the data sent from the server
     */
    protected AttributeData createHealthAttribute() {
        // Default health needs to be specified as the max health in order for maximum hearts to show correctly on mounted entities
        // Round health value up, so that Bedrock doesn't consider the entity to be dead when health is between 0 and 1
        return new AttributeData(GeyserAttributeType.HEALTH.getBedrockIdentifier(), 0f, this.maxHealth, (float) Math.ceil(this.health), this.maxHealth);
    }

    @Override
    public boolean isAlive() {
        return this.valid && health > 0f;
    }

    @Override
    public InteractionResult interact(Hand hand) {
        GeyserItemStack itemStack = session.getPlayerInventory().getItemInHand(hand);
        if (itemStack.is(Items.NAME_TAG)) {
            InteractionResult result = checkInteractWithNameTag(itemStack);
            if (result.consumesAction()) {
                return result;
            }
        }

        final Equippable equippable = itemStack.getComponent(DataComponentTypes.EQUIPPABLE);
        if (equippable != null && equippable.equipOnInteract() && this.isAlive()) {
            if (isEquippableInSlot(itemStack, equippable.slot()) && getItemInSlot(equippable.slot()).isEmpty()) {
                return InteractionResult.SUCCESS;
            }
        }

        return super.interact(hand);
    }

    @Override
    public void moveRelative(double relX, double relY, double relZ, float yaw, float pitch, float headYaw, boolean isOnGround) {
        if (this instanceof ClientVehicle clientVehicle && clientVehicle.shouldSimulateMovement()) {
            return;
        }

        boolean moves = relX != 0 || relY != 0 || relZ != 0;
        if (shouldLerp() && moves && position.distanceSquared(session.getPlayerEntity().position()) < 4096) {
            moveVehicleComponent(relX, relY, relZ);
            lerpRelative(relX, relY, relZ, yaw, pitch, headYaw, isOnGround);
            return;
        }

        Vector3f lerpTarget = moves ? endLerp() : null;
        if (lerpTarget != null) {
            // The server's delta is relative to the lerp target, which the entity has not reached
            // yet. Move there in one absolute step: a relative one from here would leave the entity
            // short by the unfinished part.
            moveVehicleComponent(relX, relY, relZ);
            moveAbsoluteRaw(lerpTarget.add(relX, relY, relZ), yaw, pitch, headYaw, isOnGround, false);
        } else {
            // Entity#moveRelativeRaw moves the vehicle component itself
            super.moveRelative(relX, relY, relZ, yaw, pitch, headYaw, isOnGround);
        }
    }

    /**
     * Moves the vehicle component of a {@link ClientVehicle} along with a server update that does
     * not go through {@link Entity#moveRelativeRaw}, which would move it itself.
     */
    private void moveVehicleComponent(double relX, double relY, double relZ) {
        if (this instanceof ClientVehicle clientVehicle) {
            clientVehicle.getVehicleComponent().moveRelative(relX, relY, relZ);
        }
    }

    @Override
    public void moveAbsolute(Vector3f position, float yaw, float pitch, float headYaw, boolean isOnGround, boolean teleported) {
        // It's vanilla behaviour to lerp if the position is within 64 blocks
        moveOrLerp(position, yaw, pitch, headYaw, isOnGround, teleported, position.distanceSquared(this.position) < 4096);
    }

    /**
     * Moves to the target of a teleport, interpolated unless {@code snap} is set. The target goes
     * in as is: as a delta from the shown position it would be added to the target of a running
     * interpolation and overshoot by the part not interpolated yet.
     */
    @Override
    public void teleport(Vector3f position, float yaw, float pitch, boolean isOnGround, boolean snap) {
        // As in Entity#teleport, the head yaw follows the yaw
        moveOrLerp(position, yaw, pitch, yaw, isOnGround, snap, !snap);
    }

    /**
     * Interpolates to the position if {@code interpolate} is set and Geyser interpolates this
     * entity, otherwise moves there at once.
     */
    private void moveOrLerp(Vector3f position, float yaw, float pitch, float headYaw, boolean isOnGround, boolean teleported, boolean interpolate) {
        // We also check if the position is close enough to the player position to see if it can
        // actually affect anything to save network.
        if (interpolate && shouldLerp() && position.distanceSquared(session.getPlayerEntity().position()) < 4096) {
            lerpAbsolute(position, yaw, pitch, headYaw, isOnGround);
        } else {
            // This position replaces any lerp target, even when it equals where the lerp is now.
            // Unlike the Java client: its interpolation handler survives a snap and shifts its
            // target by the jump, so the entity ends past the new position until the next update.
            cancelLerp();
            super.moveAbsolute(position, yaw, pitch, headYaw, isOnGround, teleported);
        }
    }

    public boolean shouldLerp() {
        // We shouldn't lerp the vehicle if the client is controlling is, or we're controlling it.
        if (this instanceof ClientVehicle clientVehicle) {
            return !clientVehicle.shouldSimulateMovement() && !session.isInClientPredictedVehicle();
        }
        return true;
    }

    private synchronized void lerpRelative(double relX, double relY, double relZ, float yaw, float pitch, float headYaw, boolean isOnGround) {
        this.dirtyPitch = pitch != this.pitch;
        this.dirtyYaw = yaw != this.yaw;
        this.dirtyHeadYaw = headYaw != this.headYaw;

        setYaw(yaw);
        setPitch(pitch);
        setHeadYaw(headYaw);
        setOnGround(isOnGround);

        // Build on the outstanding target while the lerp is running, so an update that arrives
        // mid-lerp does not lose the remainder of the previous one.
        this.lerpPosition = serverPosition().add(relX, relY, relZ);
        startLerp();
    }

    @Override
    public synchronized Vector3f serverPosition() {
        return isLerping() ? lerpPosition : position;
    }

    private synchronized void lerpAbsolute(Vector3f position, float yaw, float pitch, float headYaw, boolean isOnGround) {
        this.dirtyPitch = this.dirtyYaw = this.dirtyHeadYaw = true;

        setYaw(yaw);
        setPitch(pitch);
        setHeadYaw(headYaw);
        setOnGround(isOnGround);

        this.lerpPosition = position;
        startLerp();
    }

    @Override
    public void despawnEntity() {
        cancelLerp();
        super.despawnEntity();
    }

    /**
     * Drops the pending lerp steps, including one that is already scheduled.
     */
    protected synchronized void cancelLerp() {
        lerpGeneration++;
        if (lerpFuture != null) {
            lerpFuture.cancel(false);
            lerpFuture = null;
        }
        lerpSteps = 0;
    }

    /**
     * Whether the lerp is still running: steps remain and nothing else has moved the entity since
     * the lerp last did. Caller holds the entity monitor.
     */
    private boolean isLerping() {
        // == rather than Vector3f#equals, which tells -0.0 from 0.0: a rotation update adds a zero
        // delta and can flip the sign of a zero coordinate without moving the entity
        return lerpSteps > 0 && position.getX() == lerpLastPosition.getX()
            && position.getY() == lerpLastPosition.getY() && position.getZ() == lerpLastPosition.getZ();
    }

    /**
     * Ends a running lerp and returns its target, or null if no lerp is running.
     */
    private synchronized @Nullable Vector3f endLerp() {
        if (!isLerping()) {
            return null;
        }
        Vector3f target = lerpPosition;
        cancelLerp();
        return target;
    }

    /**
     * Drops the pending lerp steps once this session moves the entity itself: they would pull it
     * back toward an old server target, even if control returns to the server before they run.
     */
    private synchronized void cancelLerpIfMovedBySession() {
        if (isMovedBySession()) {
            cancelLerp();
        }
    }

    /**
     * Starts or restarts the lerp toward {@link #lerpPosition}, sending the first step now. The step
     * count follows the measured interval between Java updates, one step per server tick and at most
     * {@link #MAX_LERP_STEPS}, and the steps are spaced evenly across that interval. Caller holds the
     * entity monitor.
     */
    private void startLerp() {
        long now = System.nanoTime();
        float tickMs = session.getMillisecondsPerTick();
        if (lastMoveNanos != 0) {
            float interval = (now - lastMoveNanos) / 1_000_000f;
            // Only intervals that look like a regular update cadence feed the estimate; a mob that
            // stood still for a while must not stretch it.
            if (interval >= tickMs * 0.5f && interval <= tickMs * MAX_LERP_STEPS * 1.5f) {
                measuredIntervalMs = measuredIntervalMs == 0 ? interval : (measuredIntervalMs + interval) * 0.5f;
            }
        }
        lastMoveNanos = now;

        float interval = measuredIntervalMs == 0 ? tickMs * MAX_LERP_STEPS : measuredIntervalMs;
        int steps = Math.max(1, Math.min(MAX_LERP_STEPS, Math.round(interval / tickMs)));
        this.stepIntervalMs = interval / steps;
        this.lerpSteps = steps;

        int generation = ++lerpGeneration;
        ScheduledFuture<?> pending = this.lerpFuture;
        if (pending != null) {
            pending.cancel(false);
            this.lerpFuture = null;
        }
        // The new lerp starts from wherever the entity is now
        this.lerpLastPosition = this.position;
        lerpStep(generation);
    }

    private synchronized void lerpStep(int generation) {
        if (generation != lerpGeneration || !valid) {
            return;
        }
        if (!isLerping() || isMovedBySession()) {
            // Something else moved the entity since the last step, or this session moves it now,
            // for example after the player took out the item that steers it. The remaining steps
            // toward the old server target would pull it back and force move the client.
            // Known limit: if control returns to the server before the session moved the entity,
            // the lerp is dropped all the same, and the entity stays short of the server target
            // until the next absolute position update. Telling that apart needs tracking of
            // control transitions.
            cancelLerp();
            return;
        }
        float time = 1.0f / this.lerpSteps;
        moveLerpStep(Vector3f.from(
            GenericMath.lerp(this.position.getX(), this.lerpPosition.getX(), time),
            GenericMath.lerp(this.position.getY(), this.lerpPosition.getY(), time),
            GenericMath.lerp(this.position.getZ(), this.lerpPosition.getZ(), time)));
        this.lerpLastPosition = this.position;
        this.dirtyPitch = this.dirtyYaw = this.dirtyHeadYaw = false;

        this.lerpSteps--;
        if (this.lerpSteps > 0) {
            this.lerpFuture = session.scheduleInEventLoop(() -> lerpStep(generation),
                    (long) (stepIntervalMs * 1000), TimeUnit.MICROSECONDS);
        }
    }

    /**
     * Moves the entity one interpolation step, to {@code position}, and sends the client a snap
     * there, since Geyser interpolates and the client must not interpolate again. The raw move
     * paths do not run for a step, so subclasses that do more on each move than set the position
     * extend this. Caller holds the entity monitor.
     */
    protected void moveLerpStep(Vector3f position) {
        MoveEntityDeltaPacket moveEntityPacket = new MoveEntityDeltaPacket();
        moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.TELEPORTING);
        // Since 26.40 the snap is its own field instead of that flag
        moveEntityPacket.setForceMove(true);
        moveEntityPacket.setRuntimeEntityId(geyserId);
        // Since 26.40 the ground state is its own field instead of that flag
        moveEntityPacket.setOnGround(onGround);
        if (onGround) {
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.ON_GROUND);
        }
        if (position.getX() != this.position.getX()) {
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_X);
        }
        if (position.getY() != this.position.getY()) {
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_Y);
        }
        if (position.getZ() != this.position.getZ()) {
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_Z);
        }
        // A Bedrock rotation part need not follow the Java part of the same name (an armor stand
        // shows its yaw in all three), so any change sends the whole rotation
        if (this.dirtyPitch || this.dirtyYaw || this.dirtyHeadYaw) {
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_PITCH);
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_YAW);
            moveEntityPacket.getFlags().add(MoveEntityDeltaPacket.Flag.HAS_HEAD_YAW);
        }
        this.position = position;
        Vector3f bedrockPosition = bedrockPosition();
        moveEntityPacket.setX(bedrockPosition.getX());
        moveEntityPacket.setY(bedrockPosition.getY());
        moveEntityPacket.setZ(bedrockPosition.getZ());
        Vector3f bedrockRotation = bedrockRotation();
        moveEntityPacket.setPitch(bedrockRotation.getX());
        moveEntityPacket.setYaw(bedrockRotation.getY());
        moveEntityPacket.setHeadYaw(bedrockRotation.getZ());

        session.sendUpstreamPacket(moveEntityPacket);
    }

    /**
     * Whether this session moves the entity itself: Geyser simulates it, or the client predicts it
     * as the player's vehicle. Unlike {@link #shouldLerp()}, the client prediction case only covers
     * the player's own vehicle, so other vehicles still finish their interpolation.
     */
    private boolean isMovedBySession() {
        return this instanceof ClientVehicle clientVehicle && (clientVehicle.shouldSimulateMovement()
            || session.isInClientPredictedVehicle() && session.getPlayerEntity().getVehicle() == this);
    }

    @Override
    public void tick() {
        // Kept for the subclasses that call up into it; movement is stepped from startLerp() on arrival.
    }

    @Override
    public boolean setBoundingBoxHeight(float height) {
        if (valid && this instanceof ClientVehicle clientVehicle) {
            clientVehicle.getVehicleComponent().setHeight(height);
        }

        return super.setBoundingBoxHeight(height);
    }

    @Override
    public void setBoundingBoxWidth(float width) {
        if (valid && this instanceof ClientVehicle clientVehicle) {
            clientVehicle.getVehicleComponent().setWidth(width);
        }

        super.setBoundingBoxWidth(width);
    }

    /**
     * Checks to see if a nametag interaction would go through.
     */
    // Implementation note for 1.20.5: this code was moved to the NameTag item.
    protected final InteractionResult checkInteractWithNameTag(GeyserItemStack itemStack) {
        if (itemStack.getComponent(DataComponentTypes.CUSTOM_NAME) != null) {
            // The mob shall be named
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    public void updateArmor() {
        if (!valid) return;

        GeyserItemStack helmet = getItemInSlot(EquipmentSlot.HELMET);
        GeyserItemStack chestplate = getItemInSlot(EquipmentSlot.CHESTPLATE);
        // If an entity has a banner on them, it will be in the helmet slot in Java but the chestplate spot in Bedrock
        // But don't overwrite the chestplate if it isn't empty
        if (chestplate.isEmpty() && helmet.is(session, ItemTag.BANNERS)) {
            chestplate = helmet;
            helmet = GeyserItemStack.EMPTY;
        } else if (chestplate.is(session, ItemTag.BANNERS)) {
            // Prevent chestplate banners from showing erroneously
            chestplate = GeyserItemStack.EMPTY;
        }

        MobArmorEquipmentPacket armorEquipmentPacket = new MobArmorEquipmentPacket();
        armorEquipmentPacket.setRuntimeEntityId(geyserId);
        armorEquipmentPacket.setHelmet(translateEquipment(helmet, EquipmentSlot.HELMET));
        armorEquipmentPacket.setChestplate(translateEquipment(chestplate, EquipmentSlot.CHESTPLATE));
        armorEquipmentPacket.setLeggings(translateEquipment(getItemInSlot(EquipmentSlot.LEGGINGS), EquipmentSlot.LEGGINGS));
        armorEquipmentPacket.setBoots(translateEquipment(getItemInSlot(EquipmentSlot.BOOTS), EquipmentSlot.BOOTS));
        armorEquipmentPacket.setBody(translateEquipment(getItemInSlot(EquipmentSlot.BODY), EquipmentSlot.BODY));

        session.sendUpstreamPacket(armorEquipmentPacket);
    }

    /**
     * Translates an item this entity has equipped, as Bedrock should see it in the given slot.
     */
    protected ItemData translateEquipment(GeyserItemStack stack, EquipmentSlot slot) {
        return ItemTranslator.translateToBedrock(session, stack);
    }

    public void updateMainHand() {
        if (!valid) return;

        MobEquipmentPacket handPacket = new MobEquipmentPacket();
        handPacket.setRuntimeEntityId(geyserId);
        handPacket.setItem(translateEquipment(getMainHandItem(), EquipmentSlot.MAIN_HAND));
        handPacket.setHotbarSlot(-1);
        handPacket.setInventorySlot(0);
        handPacket.setContainerId(ContainerId.INVENTORY);

        session.sendUpstreamPacket(handPacket);
    }

    public void updateOffHand() {
        if (!valid) return;

        MobEquipmentPacket offHandPacket = new MobEquipmentPacket();
        offHandPacket.setRuntimeEntityId(geyserId);
        offHandPacket.setItem(translateEquipment(getOffHandItem(), EquipmentSlot.OFF_HAND));
        offHandPacket.setHotbarSlot(-1);
        offHandPacket.setInventorySlot(0);
        offHandPacket.setContainerId(ContainerId.OFFHAND);

        session.sendUpstreamPacket(offHandPacket);
    }

    /**
     * Called when a SWING_ARM animation packet is received
     *
     * @return true if an ATTACK_START event should be used instead
     */
    public boolean useArmSwingAttack() {
        return false;
    }

    /**
     * Attributes are properties of an entity that are generally more runtime-based instead of permanent properties.
     * Movement speed, current attack damage with a weapon, current knockback resistance.
     *
     * @param attributes the Java list of attributes sent from the server
     */
    public void updateBedrockAttributes(GeyserSession session, List<Attribute> attributes) {
        if (!valid) return;

        List<AttributeData> newAttributes = new ArrayList<>();

        for (Attribute attribute : attributes) {
            // Convert the attribute to a Bedrock version, if relevant
            updateAttribute(attribute, newAttributes);
        }

        if (newAttributes.isEmpty()) {
            // If there are Java-only attributes or only attributes that are not translated by us
            return;
        }

        UpdateAttributesPacket updateAttributesPacket = new UpdateAttributesPacket();
        updateAttributesPacket.setRuntimeEntityId(geyserId);
        updateAttributesPacket.setAttributes(newAttributes);
        session.sendUpstreamPacket(updateAttributesPacket);
    }

    /**
     * Takes the Java attribute and adds it to newAttributes as a Bedrock-formatted attribute
     */
    protected void updateAttribute(Attribute javaAttribute, List<AttributeData> newAttributes) {
        if (javaAttribute.getType() instanceof AttributeType.Builtin type) {
            switch (type) {
                case MAX_HEALTH -> {
                    // Since 1.18.0, setting the max health to 0 or below causes the entity to die on Bedrock but not on Java
                    // See https://github.com/GeyserMC/Geyser/issues/2971
                    this.maxHealth = Math.max((float) AttributeUtils.calculateValue(javaAttribute), 1f);
                    newAttributes.add(createHealthAttribute());
                }
                case MOVEMENT_SPEED -> {
                    AttributeData attributeData = calculateAttribute(javaAttribute, GeyserAttributeType.MOVEMENT_SPEED);
                    newAttributes.add(attributeData);
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setMoveSpeed(attributeData.getValue());
                    }
                }
                case STEP_HEIGHT -> {
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setStepHeight((float) AttributeUtils.calculateValue(javaAttribute));
                    }
                }
                case GRAVITY ->  {
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setGravity(AttributeUtils.calculateValue(javaAttribute));
                    }
                }
                case ATTACK_DAMAGE -> newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.ATTACK_DAMAGE));
                case FLYING_SPEED -> {
                    AttributeData attributeData = calculateAttribute(javaAttribute, GeyserAttributeType.FLYING_SPEED);
                    newAttributes.add(attributeData);
                    if (this instanceof HappyGhastEntity ghast && ghast.getVehicleComponent() instanceof HappyGhastVehicleComponent component) {
                        component.setFlyingSpeed(attributeData.getValue());
                    }
                }
                case FOLLOW_RANGE -> newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.FOLLOW_RANGE));
                case KNOCKBACK_RESISTANCE -> newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.KNOCKBACK_RESISTANCE));
                case JUMP_STRENGTH -> newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.HORSE_JUMP_STRENGTH));
                case SCALE -> {
                    // Attribute on Java, entity data on Bedrock
                    setAttributeScale((float) AttributeUtils.calculateValue(javaAttribute));
                    updateBedrockMetadata();
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setScale(scale * attributeScale);
                    }
                }
                case WATER_MOVEMENT_EFFICIENCY -> {
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setWaterMovementEfficiency(AttributeUtils.calculateValue(javaAttribute));
                    }
                }
                case MOVEMENT_EFFICIENCY -> {
                    if (this instanceof ClientVehicle clientVehicle) {
                        clientVehicle.getVehicleComponent().setMovementEfficiency(AttributeUtils.calculateValue(javaAttribute));
                    }
                }
                case FRICTION_MODIFIER -> {
                    newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.FRICTION_MODIFIER));
                }
                case BOUNCINESS -> {
                    newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.BOUNCINESS));
                }
                case AIR_DRAG_MODIFIER -> {
                    newAttributes.add(calculateAttribute(javaAttribute, GeyserAttributeType.AIR_DRAG_MODIFIER));
                }
            }
        }
    }

    protected boolean hasBodyArmor() {
        return this.hasValidEquippableItemForSlot(EquipmentSlot.BODY);
    }

    private boolean hasValidEquippableItemForSlot(EquipmentSlot slot) {
        // MojMap LivingEntity#hasItemInSlot
        GeyserItemStack itemInSlot = equipment.get(slot);
        if (itemInSlot != null) {
            // MojMap LivingEntity#isEquippableInSlot
            Equippable equippable = itemInSlot.getComponent(DataComponentTypes.EQUIPPABLE);
            if (equippable != null) {
                return slot == equippable.slot() &&
                    canUseSlot(slot) &&
                    EntityUtils.equipmentUsableByEntity(session.javaRegistries(), equippable, javaDefinition);
            } else {
                return slot == EquipmentSlot.MAIN_HAND && canUseSlot(EquipmentSlot.MAIN_HAND);
            }
        }

        return false;
    }

    public final boolean isEquippableInSlot(GeyserItemStack item, EquipmentSlot slot) {
        Equippable equippable = item.getComponent(DataComponentTypes.EQUIPPABLE);
        if (equippable == null) {
            return slot == EquipmentSlot.MAIN_HAND && this.canUseSlot(EquipmentSlot.MAIN_HAND);
        } else {
            return slot == equippable.slot() && this.canUseSlot(equippable.slot()) && EntityUtils.equipmentUsableByEntity(session.javaRegistries(), equippable, javaDefinition);
        }
    }

    protected boolean canUseSlot(EquipmentSlot slot) {
        return true;
    }

    /**
     * Calculates the complete attribute value to send to Bedrock. Will be overriden if attributes need to be cached.
     */
    protected AttributeData calculateAttribute(Attribute javaAttribute, GeyserAttributeType type) {
        return type.getAttribute((float) AttributeUtils.calculateValue(javaAttribute));
    }
}
