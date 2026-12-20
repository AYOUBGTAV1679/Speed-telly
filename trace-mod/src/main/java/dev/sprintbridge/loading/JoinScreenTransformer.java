package dev.sprintbridge.loading;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** Check both vanilla constructors before server resolution or thread startup.
 * Only GuiConnecting changes. The original path is used for allowed hosts. */
public final class JoinScreenTransformer implements IClassTransformer {
    private static final String MARKER = "dev/sprintbridge/client/ServerPolicy$GuardedConnection";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.client.multiplayer.GuiConnecting".equals(transformedName))
            return bytes;
        ClassNode type = new ClassNode();
        new ClassReader(bytes).accept(type, ClassReader.EXPAND_FRAMES);
        if (type.interfaces.contains(MARKER)) return bytes;
        int patched = 0;
        for (MethodNode method : type.methods) {
            if (!method.name.equals("<init>")) continue;
            Type[] args = Type.getArgumentTypes(method.desc);
            if (args.length != 3 && args.length != 4) continue;
            if (args[2].getSort() != Type.OBJECT) continue;
            for (AbstractInsnNode n = method.instructions.getFirst(); n != null; n = n.getNext()) {
                if (n.getOpcode() != Opcodes.INVOKESPECIAL) continue;
                MethodInsnNode call = (MethodInsnNode)n;
                if (!type.superName.equals(call.owner) || !call.name.equals("<init>")) continue;
                InsnList guard = new InsnList();
                LabelNode proceed = new LabelNode();
                guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
                guard.add(new VarInsnNode(Opcodes.ALOAD, 1));
                guard.add(new VarInsnNode(Opcodes.ALOAD, 3));
                guard.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "dev/sprintbridge/client/ServerJoinGuard", "deny",
                        "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z", false));
                guard.add(new JumpInsnNode(Opcodes.IFEQ, proceed));
                guard.add(new InsnNode(Opcodes.RETURN));
                guard.add(proceed);
                method.instructions.insert(n, guard);
                patched++;
                break;
            }
        }
        // A partial patch must not mark the guard as available.
        if (patched != 2) return bytes;
        type.interfaces.add(MARKER);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        type.accept(writer);
        return writer.toByteArray();
    }
}
