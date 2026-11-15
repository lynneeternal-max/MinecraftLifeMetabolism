package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.ConsumptionAnimation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sync the accepted Start-event duration to the eater and all tracking clients. */
@Mixin(LivingEntity.class)
public abstract class ConsumptionAnimationMixin implements ConsumptionAnimation {
    @Unique
    private static final EntityDataAccessor<CompoundTag> MLMETABOLISM_USE_TIMING =
            SynchedEntityData.defineId(LivingEntity.class, EntityDataSerializers.COMPOUND_TAG);
    @Shadow protected int useItemRemaining;
    @Shadow @Final protected static EntityDataAccessor<Byte> DATA_LIVING_ENTITY_FLAGS;
    @Unique private int mlmetabolism$duration;
    @Unique private boolean mlmetabolism$starting;
    @Unique private boolean mlmetabolism$pendingTiming;

    @Inject(method = "defineSynchedData", at = @At("TAIL"))
    private void mlmetabolism$defineTiming(SynchedEntityData.Builder builder, CallbackInfo ci) {
        builder.define(MLMETABOLISM_USE_TIMING, new CompoundTag());
    }

    @Inject(method = "startUsingItem", at = @At("HEAD"))
    private void mlmetabolism$beforeStart(InteractionHand hand, CallbackInfo ci) {
        mlmetabolism$starting = !((LivingEntity) (Object) this).isUsingItem();
    }

    @Inject(method = "startUsingItem", at = @At("TAIL"))
    private void mlmetabolism$publishTiming(InteractionHand hand, CallbackInfo ci) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!mlmetabolism$starting || !(entity instanceof ServerPlayer) || !entity.isUsingItem()
                || useItemRemaining <= 0) return;
        UseAnim animation = entity.getUseItem().getUseAnimation();
        if (animation != UseAnim.EAT && animation != UseAnim.DRINK) return;
        // Capture the final duration after all Start listeners, including fatigue and exemptions.
        mlmetabolism$duration = useItemRemaining;
        CompoundTag timing = new CompoundTag();
        timing.putInt("duration", mlmetabolism$duration);
        timing.putLong("started", entity.level().getGameTime());
        timing.putBoolean("offhand", hand == InteractionHand.OFF_HAND);
        entity.getEntityData().set(MLMETABOLISM_USE_TIMING, timing);
    }

    @Inject(method = "onSyncedDataUpdated", at = @At("TAIL"))
    private void mlmetabolism$receiveTiming(EntityDataAccessor<?> key, CallbackInfo ci) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!entity.level().isClientSide) return;
        if (!MLMETABOLISM_USE_TIMING.equals(key) && !DATA_LIVING_ENTITY_FLAGS.equals(key)) return;
        if (!entity.isUsingItem()) {
            mlmetabolism$duration = 0;
            return;
        }
        // Flags and timing can arrive in either order, including when first tracking an eater.
        mlmetabolism$pendingTiming = true;
        mlmetabolism$applyTiming();
    }

    @Inject(method = "updateUsingItem", at = @At("HEAD"))
    private void mlmetabolism$awaitEquipment(ItemStack stack, CallbackInfo ci) {
        // Initial tracking sends equipment after metadata; wait until vanilla resolves the held stack.
        if (mlmetabolism$pendingTiming) mlmetabolism$applyTiming();
    }

    @Unique
    private void mlmetabolism$applyTiming() {
        LivingEntity entity = (LivingEntity) (Object) this;
        CompoundTag timing = entity.getEntityData().get(MLMETABOLISM_USE_TIMING);
        int duration = timing.getInt("duration");
        if (duration <= 0) {
            mlmetabolism$duration = 0;
            mlmetabolism$pendingTiming = false;
            return;
        }
        if (entity.getUseItem().isEmpty()) return;
        mlmetabolism$pendingTiming = false;
        UseAnim animation = entity.getUseItem().getUseAnimation();
        if ((animation != UseAnim.EAT && animation != UseAnim.DRINK)
                || timing.getBoolean("offhand") != (entity.getUsedItemHand() == InteractionHand.OFF_HAND)) return;
        mlmetabolism$duration = duration;
        long elapsed = Math.clamp(entity.level().getGameTime() - timing.getLong("started"), 0L, (long) duration);
        useItemRemaining = duration - (int) elapsed;
    }

    @Inject(method = "stopUsingItem", at = @At("TAIL"))
    private void mlmetabolism$clearTiming(CallbackInfo ci) {
        mlmetabolism$duration = 0;
        mlmetabolism$pendingTiming = false;
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!entity.level().isClientSide && !entity.getEntityData().get(MLMETABOLISM_USE_TIMING).isEmpty())
            entity.getEntityData().set(MLMETABOLISM_USE_TIMING, new CompoundTag());
    }

    @Override
    public int mlmetabolism$useDuration() { return mlmetabolism$duration; }

    @Redirect(method = {"getTicksUsingItem", "shouldTriggerItemUseEffects"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getUseDuration(Lnet/minecraft/world/entity/LivingEntity;)I"))
    private int mlmetabolism$elapsedAndEffects(ItemStack stack, LivingEntity entity) {
        return ConsumptionAnimation.duration(stack, entity);
    }
}
