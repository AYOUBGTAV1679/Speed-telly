import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Relocates the agent's private ASM dependency without shipping ASM globally. */
public final class RelocateAsm {
    private static final String FROM = "org/objectweb/asm/";
    private static final String TO = "dev/ayoub/stbcamera/asm/";

    private static final class PrivateAsmRemapper extends Remapper {
        @Override public String map(String internalName) {
            return internalName != null && internalName.startsWith(FROM)
                    ? TO + internalName.substring(FROM.length()) : internalName;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("usage: RelocateAsm input.jar output.jar");
        JarFile input = new JarFile(args[0]);
        Set<String> names = new HashSet<String>();
        try (JarOutputStream output = new JarOutputStream(new FileOutputStream(args[1]))) {
            Enumeration<JarEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String oldName = entry.getName();
                String newName = oldName.startsWith(FROM)
                        ? TO + oldName.substring(FROM.length()) : oldName;
                if (!names.add(newName)) throw new IllegalStateException("duplicate relocated entry: " + newName);
                JarEntry target = new JarEntry(newName);
                if (entry.getTime() >= 0) target.setTime(entry.getTime());
                output.putNextEntry(target);
                if (!entry.isDirectory()) {
                    byte[] bytes;
                    try (InputStream stream = input.getInputStream(entry)) {
                        bytes = readAll(stream);
                    }
                    if (oldName.endsWith(".class")) {
                        ClassReader reader = new ClassReader(bytes);
                        ClassWriter writer = new ClassWriter(0);
                        reader.accept(new ClassRemapper(writer, new PrivateAsmRemapper()), 0);
                        bytes = writer.toByteArray();
                    }
                    output.write(bytes);
                }
                output.closeEntry();
            }
        } finally {
            input.close();
        }
    }

    private static byte[] readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) >= 0) out.write(buffer, 0, count);
        return out.toByteArray();
    }
}
