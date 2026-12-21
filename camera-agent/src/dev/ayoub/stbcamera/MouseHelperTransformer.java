package dev.ayoub.stbcamera;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Injects a tiny post-mouse-read callback, equivalent to SpeedTelly's ControlledMouse wrapper. */
final class MouseHelperTransformer implements ClassFileTransformer {
    private final String targetClass;
    private final String targetMethod;

    MouseHelperTransformer(String targetClass, String targetMethod) {
        this.targetClass = targetClass;
        this.targetMethod = targetMethod;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain domain, byte[] bytes) {
        if (!targetClass.equals(className)) return null;
        try {
            final boolean[] changed = new boolean[] { false };
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (!targetMethod.equals(name) || !"()V".equals(descriptor)) return mv;
                    changed[0] = true;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.RETURN) {
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                        "dev/ayoub/stbcamera/GameCamera",
                                        "afterMouseXYChange",
                                        "(Ljava/lang/Object;)V",
                                        false);
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
            };
            reader.accept(visitor, 0);
            return changed[0] ? writer.toByteArray() : null;
        } catch (Throwable ex) {
            System.err.println("[STB Camera Agent] MouseHelper transform failed: " + ex);
            return null;
        }
    }
}
