package com.adventurersmod.client;

import com.adventurersmod.entity.Adventurer;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.UUID;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;

/** Renders adventurers with the player model and the default player skins (wide and slim arms). */
public final class AdventurerRenderer extends HumanoidMobRenderer<Adventurer, AvatarRenderState, PlayerModel> {
    private final PlayerModel wide, slim;

    public AdventurerRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new PlayerModel(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.5f);
        this.wide = this.model;
        this.slim = new PlayerModel(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        this.addLayer(new HumanoidArmorLayer<>(this, ArmorModelSet.bake(ModelLayers.PLAYER_ARMOR, ctx.getModelSet(), part -> new PlayerModel(part, false)), ctx.getEquipmentRenderer()));
    }

    @Override public AvatarRenderState createRenderState() { return new AvatarRenderState(); }

    @Override public void extractRenderState(Adventurer e, AvatarRenderState s, float partial) {
        super.extractRenderState(e, s, partial);
        s.skin = DefaultPlayerSkin.get(new UUID(0L, e.skinIndex()));
        s.id = e.getId();
    }

    @Override public void submit(AvatarRenderState s, PoseStack pose, SubmitNodeCollector c, CameraRenderState cam) {
        this.model = s.skin.model() == PlayerModelType.SLIM ? slim : wide;
        super.submit(s, pose, c, cam);
    }

    @Override public Identifier getTextureLocation(AvatarRenderState s) { return s.skin.body().texturePath(); }
}
