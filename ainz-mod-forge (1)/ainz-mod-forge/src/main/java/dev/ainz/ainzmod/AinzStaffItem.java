package dev.ainz.ainzmod;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Right-click = cast current spell. Sneak + right-click = switch spell.
 */
public class AinzStaffItem extends Item {

    private static final String[] SPELLS = {
            "Grasp Heart", "Fly", "Fireball", "Summon Death Knights", "Aura of Despair",
            "The Goal of All Life is Death"
    };
    // cooldown in ticks (20 ticks = 1 second)
    private static final int[] COOLDOWN = {200, 20, 40, 600, 400, 3600};

    public AinzStaffItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        int s = stack.getOrCreateTag().getInt("Spell");
        tooltip.add(Component.literal("Spell: " + SPELLS[s]).withStyle(ChatFormatting.DARK_PURPLE));
        tooltip.add(Component.literal("Sneak + Right-click to switch").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        CompoundTag tag = stack.getOrCreateTag();
        int spell = tag.getInt("Spell");

        // switch spell
        if (player.isShiftKeyDown()) {
            spell = (spell + 1) % SPELLS.length;
            tag.putInt("Spell", spell);
            if (!level.isClientSide) {
                player.displayClientMessage(
                        Component.literal("Spell: " + SPELLS[spell]).withStyle(ChatFormatting.LIGHT_PURPLE), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }

        if (level.isClientSide) return InteractionResultHolder.success(stack);

        // per-spell cooldown (you can still switch spells while one is cooling down)
        String key = "cd" + spell;
        long now = level.getGameTime();
        if (now < tag.getLong(key)) {
            long left = (tag.getLong(key) - now) / 20 + 1;
            player.displayClientMessage(
                    Component.literal(SPELLS[spell] + " recharging: " + left + "s").withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        }

        ServerLevel sl = (ServerLevel) level;
        boolean ok = switch (spell) {
            case 0 -> graspHeart(sl, player);
            case 1 -> fly(sl, player);
            case 2 -> fireball(sl, player);
            case 3 -> summonKnights(sl, player);
            case 4 -> despairAura(sl, player);
            case 5 -> goalOfAllLifeIsDeath(sl, player);
            default -> false;
        };

        if (ok) tag.putLong(key, now + COOLDOWN[spell]);
        return ok ? InteractionResultHolder.success(stack) : InteractionResultHolder.fail(stack);
    }

    // ---- Grasp Heart: instantly kills the targeted mob (strong bosses resist) ----
    private boolean graspHeart(ServerLevel l, Player p) {
        Vec3 start = p.getEyePosition();
        Vec3 dir = p.getViewVector(1.0f);
        Vec3 end = start.add(dir.scale(30));
        AABB box = p.getBoundingBox().expandTowards(dir.scale(30)).inflate(1.0);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p, start, end, box,
                e -> e instanceof LivingEntity && !e.isSpectator() && e.isPickable(), 30 * 30);
        if (hit == null) {
            p.displayClientMessage(Component.literal("No target.").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        LivingEntity t = (LivingEntity) hit.getEntity();
        l.playSound(null, p.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.6f, 1.6f);
        if (t.getMaxHealth() > 100) { // Ender Dragon / Warden-class: resists
            p.displayClientMessage(
                    Component.literal("The target resisted Grasp Heart!").withStyle(ChatFormatting.RED), true);
            return true;
        }
        l.sendParticles(ParticleTypes.SOUL, t.getX(), t.getY(0.5), t.getZ(), 40, 0.3, 0.5, 0.3, 0.05);
        t.hurt(l.damageSources().genericKill(), Float.MAX_VALUE);
        return true;
    }

    // ---- Fly: dash in the look direction, no fall damage ----
    private boolean fly(ServerLevel l, Player p) {
        Vec3 dir = p.getViewVector(1.0f).scale(2.0);
        p.setDeltaMovement(dir.x, Math.max(dir.y, 0.6), dir.z);
        p.hurtMarked = true; // sync velocity to the client
        p.fallDistance = 0;
        p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 200, 0, false, false));
        l.sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY(), p.getZ(), 20, 0.3, 0.1, 0.3, 0.02);
        l.playSound(null, p.blockPosition(), SoundEvents.ENDER_DRAGON_FLAP, SoundSource.PLAYERS, 1f, 1.2f);
        return true;
    }

    // ---- Fireball ----
    private boolean fireball(ServerLevel l, Player p) {
        Vec3 d = p.getViewVector(1.0f);
        LargeFireball f = new LargeFireball(l, p, d.x, d.y, d.z, 3);
        f.setPos(p.getX() + d.x * 1.5, p.getEyeY() + d.y * 1.5, p.getZ() + d.z * 1.5);
        l.addFreshEntity(f);
        l.playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1f, 0.7f);
        return true;
    }

    // ---- Summon Death Knights: friendly iron golems with a dark name ----
    private boolean summonKnights(ServerLevel l, Player p) {
        for (int i = 0; i < 2; i++) {
            IronGolem g = EntityType.IRON_GOLEM.create(l);
            if (g == null) continue;
            g.moveTo(p.getX() + (i == 0 ? 2 : -2), p.getY(), p.getZ() + 1, p.getYRot(), 0);
            g.setPlayerCreated(true);
            g.setCustomName(Component.literal("Death Knight").withStyle(ChatFormatting.DARK_GRAY));
            g.setCustomNameVisible(true);
            g.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 6000, 1));
            g.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 6000, 1));
            l.addFreshEntity(g);
            l.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, g.getX(), g.getY() + 1, g.getZ(), 30, 0.5, 1, 0.5, 0.05);
        }
        l.playSound(null, p.blockPosition(), SoundEvents.WITHER_AMBIENT, SoundSource.PLAYERS, 1f, 0.5f);
        return true;
    }

    // ---- Aura of Despair: debuffs everything nearby ----
    private boolean despairAura(ServerLevel l, Player p) {
        AABB area = p.getBoundingBox().inflate(15);
        List<LivingEntity> list = l.getEntitiesOfClass(LivingEntity.class, area,
                e -> e != p && !(e instanceof IronGolem g && g.isPlayerCreated()));
        for (LivingEntity e : list) {
            e.addEffect(new MobEffectInstance(MobEffects.WITHER, 100, 1));
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 300, 1));
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 300, 2));
            e.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 100, 0));
        }
        l.sendParticles(ParticleTypes.SQUID_INK, p.getX(), p.getY() + 1, p.getZ(), 200, 6, 1.5, 6, 0.02);
        l.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 1f, 0.6f);
        p.displayClientMessage(
                Component.literal("Despair affects " + list.size() + " beings.").withStyle(ChatFormatting.DARK_PURPLE), true);
        return true;
    }

    // ---- The Goal of All Life is Death: instant death on every living being around you ----
    private boolean goalOfAllLifeIsDeath(ServerLevel l, Player p) {
        final double R = 25;
        AABB area = p.getBoundingBox().inflate(R);
        List<LivingEntity> list = l.getEntitiesOfClass(LivingEntity.class, area,
                e -> e != p
                        && !(e instanceof Player)                                   // players are safe
                        && !(e instanceof IronGolem g && g.isPlayerCreated())       // your Death Knights are safe
                        && e.distanceToSqr(p) <= R * R);

        l.playSound(null, p.blockPosition(), SoundEvents.WITHER_DEATH, SoundSource.PLAYERS, 2f, 0.5f);
        l.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 2f, 0.4f);
        l.sendParticles(ParticleTypes.SOUL, p.getX(), p.getY() + 1, p.getZ(), 300, 10, 2, 10, 0.08);
        l.sendParticles(ParticleTypes.SQUID_INK, p.getX(), p.getY() + 1, p.getZ(), 300, 10, 2, 10, 0.05);

        int killed = 0, resisted = 0;
        for (LivingEntity e : list) {
            if (e.getMaxHealth() > 100) { // very strong beings resist
                e.addEffect(new MobEffectInstance(MobEffects.WITHER, 200, 2));
                resisted++;
                continue;
            }
            l.sendParticles(ParticleTypes.SOUL, e.getX(), e.getY(0.5), e.getZ(), 15, 0.3, 0.5, 0.3, 0.03);
            e.hurt(l.damageSources().genericKill(), Float.MAX_VALUE);
            killed++;
        }
        // Ainz absorbs the life force: absorption hearts by kills (max 10 hearts)
        float bonus = Math.min(20f, killed);
        if (bonus > 0) p.setAbsorptionAmount(Math.max(p.getAbsorptionAmount(), bonus));

        p.displayClientMessage(Component.literal("The goal of all life is death... Slain: " + killed
                + (resisted > 0 ? " | Resisted: " + resisted : "")).withStyle(ChatFormatting.DARK_PURPLE), true);
        return true;
    }
}
