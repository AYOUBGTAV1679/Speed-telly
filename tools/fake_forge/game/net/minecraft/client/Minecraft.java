package net.minecraft.client;
import java.util.concurrent.*;
public class Minecraft {
  private static final Minecraft ME=new Minecraft();
  private static final ConcurrentLinkedQueue<Runnable> Q=new ConcurrentLinkedQueue<Runnable>();
  public Player field_71439_g=new Player(); public Object field_71462_r=null;
  public static Minecraft func_71410_x(){return ME;}
  public void func_152344_a(Runnable r){Q.add(r);}
  public static void run() throws Exception { System.out.println("READY"); while(true){Runnable r; while((r=Q.poll())!=null)r.run(); Thread.sleep(5);} }
}