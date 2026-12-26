package cc.orthrus.quadrature.mixin;

import cc.orthrus.quadrature.terrain.TerrainHook;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The game's second entity pass, drawn on both sides of water where the frame has both. The whole call is wrapped
 * because no event surrounds it and the places inside it that are already hooked see only the block entities and
 * entities of the seen cubes: the game's set of global block entities, the batch of fast ones and the overlays of
 * damaged blocks are drawn elsewhere in it. Where there is nothing to do the call is made as it was.
 */
@Mixin(EntityRenderer.class)
public abstract class MixinEntityRendererParts {

    @WrapOperation(method = "renderWorldPass", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/RenderGlobal;renderEntities(Lnet/minecraft/entity/Entity;"
            + "Lnet/minecraft/client/renderer/culling/ICamera;F)V", ordinal = 1))
    private void quadrature$partsAtWater(RenderGlobal renderGlobal, Entity viewer, ICamera camera, float partialTicks,
        Operation<Void> original) {
        RenderGlobalChunksAccess counts = (RenderGlobalChunksAccess) renderGlobal;
        int counted = counts.quadrature$countEntitiesRendered();
        TerrainHook.drawParts(() -> {
            counts.quadrature$setCountEntitiesRendered(counted);
            original.call(renderGlobal, viewer, camera, partialTicks);
        }, partialTicks);
    }
}
