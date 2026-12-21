package dev.ayoub.stbcamera;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.concurrent.atomic.AtomicInteger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Re-applies the upstream GuiConnecting constructor guard after a late attach.
 * Retransformation cannot add interfaces, so ServerPolicy's pinned readiness
 * digest is checked separately and this transformer preserves the actual
 * early constructor rejection behavior.
 */
final class JoinGuardTransformer implements ClassFileTransformer {
    private final Class<?> target;
    private final ClassLoader gameLoader;
    private volatile int patchedConstructors;

    JoinGuardTransformer(Class<?> target, ClassLoader gameLoader) {
        this.target = target;
        this.gameLoader = gameLoader;
    }

    int patchedConstructors() { return patchedConstructors; }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain domain, byte[] bytes) {
        if (classBeingRedefined != target || bytes == null) return null;
        final AtomicInteger patched = new AtomicInteger();
        final String[] superName = new String[1];
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader,
                    ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
                @Override
                protected String getCommonSuperClass(String left, String right) {
                    try {
                        Class<?> a = Class.forName(left.replace('/', '.'), false, gameLoader);
                        Class<?> b = Class.forName(right.replace('/', '.'), false, gameLoader);
                        if (a.isAssignableFrom(b)) return left;
                        if (b.isAssignableFrom(a)) return right;
                        if (a.isInterface() || b.isInterface()) return "java/lang/Object";
                        do { a = a.getSuperclass(); } while (a != null && !a.isAssignableFrom(b));
                        return a == null ? "java/lang/Object" : a.getName().replace('.', '/');
                    } catch (Throwable ignored) {
                        return "java/lang/Object";
                    }
                }
            };
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public void visit(int version, int access, String name, String signature,
                                  String parent, String[] interfaces) {
                    super.visit(version, access, name, signature, parent, interfaces);
                    superName[0] = parent;
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor base = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (!"<init>".equals(name)) return base;
                    Type[] args = Type.getArgumentTypes(descriptor);
                    if ((args.length != 3 && args.length != 4)
                            || args[2].getSort() != Type.OBJECT) return base;
                    return new MethodVisitor(Opcodes.ASM9, base) {
                        private boolean injected;
                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method,
                                                    String desc, boolean isInterface) {
                            super.visitMethodInsn(opcode, owner, method, desc, isInterface);
                            if (injected || opcode != Opcodes.INVOKESPECIAL
                                    || !"<init>".equals(method) || !owner.equals(superName[0])) return;
                            injected = true;
                            Label proceed = new Label();
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitVarInsn(Opcodes.ALOAD, 3);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                    "dev/sprintbridge/client/ServerJoinGuard", "deny",
                                    "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z", false);
                            super.visitJumpInsn(Opcodes.IFEQ, proceed);
                            super.visitInsn(Opcodes.RETURN);
                            super.visitLabel(proceed);
                            patched.incrementAndGet();
                        }
                    };
                }
            };
            reader.accept(visitor, ClassReader.EXPAND_FRAMES);
            if (patched.get() != 2) {
                System.err.println("[STB Camera Agent] Expected 2 GuiConnecting guards; found "
                        + patched.get() + ". Refusing partial server protection patch.");
                return null;
            }
            patchedConstructors = patched.get();
            return writer.toByteArray();
        } catch (Throwable ex) {
            System.err.println("[STB Camera Agent] GuiConnecting guard transform failed: " + ex);
            return null;
        }
    }
}
