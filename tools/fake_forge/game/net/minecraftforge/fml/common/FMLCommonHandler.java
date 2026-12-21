package net.minecraftforge.fml.common;
public class FMLCommonHandler { public static class Bus { public void register(Object o){} }
  public static FMLCommonHandler instance(){return new FMLCommonHandler();} public Bus bus(){return new Bus();} }