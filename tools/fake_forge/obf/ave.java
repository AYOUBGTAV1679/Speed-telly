public class ave {
  private static ave S = new ave();
  public String zzTitle = "x";
  public volatile bew qwerty;
  public bzy mo = new bzy();
  public rg render = new rg();
  public wld level = new wld();
  public Object a(Runnable r) { return null; }
  public static void main(String[] a) throws Exception {
    System.out.println("READY");
    Thread.sleep(1500);
    final ave game = S; game.qwerty = new bew();
    while (true) { Thread.sleep(50); game.qwerty.yaw += 1.0f; game.qwerty.air = !game.qwerty.air; game.mo.t = game.qwerty.air ? pa.b : pa.c; game.mo.s = pb.f; if (game.qwerty.yaw > 180) game.qwerty.yaw -= 360; }
  }
}
class bew extends bet { }
class bet extends wn { }
class wn extends pr { }
class pr extends pk { }
class pk {
  public boolean spawn; public boolean air; public boolean flag2 = true;
  public double weight = 1.0;
  public double prevA = 100.5, prevB = 64.0, prevC = -20.25;
  public double posA = 100.6, posB = 64.0, posC = -20.25;
  public double mA, mB, mC, lastA = 3, lastB = 4, lastC = 5;
  public volatile float yaw = 30f, pitch = 10f, prevYaw = 30f, prevPitch = 10f;
  public float width = 0.6f, height = 1.8f;
}

enum pa { c, b, d }
enum pb { a, f, g, h, i, j }
class bzy { public pa t = pa.c; public pb s = pb.a; public bps blockPos = new bps(3,4,5); }
class vv { public int a = 3, b = 4, c = 5; }
class bpos extends vv { }

class bps { public int x,y,z; public bps(int x,int y,int z){this.x=x;this.y=y;this.z=z;} }
interface alz { blk g(); java.util.Collection<Object> c(); }
class blk {
  final boolean full; blk(boolean f){full=f;}
  public boolean a(){return true;}        // true for air too (like requiresUpdates)
  public boolean b(){return !full;}       // opposite
  public boolean c(){return false;}       // never
  public boolean d(){return full;}        // the solid query
  public boolean e(){return full;}
  public boolean f(){return true;}
  public boolean g(){return full;}
}
class bst implements alz {
  final blk b; bst(boolean f){b=new blk(f);}
  public blk g(){return b;}
  public java.util.Collection<Object> c(){return new java.util.ArrayList<Object>();}
}
class rg { public java.util.Set<Object> s(bps p){ return new java.util.HashSet<Object>(); } }
class wld {
  static final bst AIR=new bst(false), STONE=new bst(true);
  public alz q(bps p){ return p.y<64 ? STONE : AIR; }
}
