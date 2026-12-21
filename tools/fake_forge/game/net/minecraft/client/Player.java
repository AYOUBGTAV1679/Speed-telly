package net.minecraft.client;
public class Player {
  public float field_70177_z, field_70125_A, field_70759_as, field_70758_at;
  public double field_70165_t=1, field_70163_u=64, field_70161_v=2;
  public void func_70082_c(float x,float y){field_70177_z+=x*0.15f; field_70125_A=Math.max(-90,Math.min(90,field_70125_A-y*0.15f));}
}