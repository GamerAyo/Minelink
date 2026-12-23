package minelink.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MouseHandler.class)
public interface MouseAccessor {
    @Accessor("xpos") void minelink$setX(double x);
    @Accessor("ypos") void minelink$setY(double y);
}
