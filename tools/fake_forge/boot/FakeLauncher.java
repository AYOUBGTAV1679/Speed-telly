import java.net.*; import java.io.File;
public class FakeLauncher {
  public static class Loader extends URLClassLoader {
    public Loader(URL[] u){super(u,null);}
    @Override public void addURL(URL u){super.addURL(u);}
  }
  public static void main(String[] a) throws Exception {
    Loader l=new Loader(new URL[]{new File(a[0]).toURI().toURL()});
    Thread.currentThread().setContextClassLoader(l);
    l.loadClass("net.minecraft.client.Minecraft").getMethod("run").invoke(null);
  }
}