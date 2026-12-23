package dev.ayoub.stbcamera;
import java.net.*; import java.io.File; import java.util.*;
public class T { public static void main(String[] a) throws Exception {
  List<URL> u = new ArrayList<>(); u.add(new File("/tmp/lc/LC/LC.jar").toURI().toURL());
  for (String j : new File("/tmp/cp.txt").exists() ? new String(java.nio.file.Files.readAllBytes(new File("/tmp/cp.txt").toPath())).trim().split(":") : new String[0]) if (j.endsWith(".jar")) u.add(new File(j).toURI().toURL());
  URLClassLoader cl = new URLClassLoader(u.toArray(new URL[0]), null);
  Class<?> mc = Class.forName("ave", false, cl), pos = Class.forName("cj", false, cl);
  WorldShape w = WorldShape.pick(mc, pos);
  System.out.println(w == null ? "NONE" : w.world.getName() + " : " + w.world.getType().getName() + " state=" + w.state.getDeclaringClass().getName() + "." + w.state.getName() + " -> " + w.state.getReturnType().getName() + " block=" + w.blockClass.getName() + " booleans=" + WorldShape.booleans(w.blockClass).size());
}}
