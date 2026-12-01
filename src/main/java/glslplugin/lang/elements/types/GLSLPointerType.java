package glslplugin.lang.elements.types;

import org.jetbrains.annotations.NotNull;

/** Pointer type from GL_NV_shader_buffer_load. */
public final class GLSLPointerType extends GLSLType {
    private final GLSLType pointee;

    public GLSLPointerType(@NotNull GLSLType pointee) {
        super(null);
        this.pointee = pointee;
    }

    @Override
    public @NotNull String getTypename() {
        return pointee.getTypename() + "*";
    }

    @Override
    public boolean typeEquals(GLSLType otherType) {
        return otherType instanceof GLSLPointerType pointer && pointee.typeEquals(pointer.pointee);
    }

    @Override
    public boolean isValidType() {
        return pointee.isValidType();
    }

    @Override
    public boolean isIndexable() {
        return true;
    }

    @Override
    public @NotNull GLSLType getIndexType() {
        return pointee;
    }
}
