package dev.sprintbridge.client;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Keyboard;

final class OffsetScreen extends GuiScreen implements OffsetLayout.View {
    private final GuiScreen parent;
    private final OffsetEditor editor=new OffsetEditor();
    private final Map<Integer,OffsetLayout.Action> actions=new HashMap<>();
    private final Map<Integer,OffsetEditor.Knob> sliders=new HashMap<>();
    private GuiButton dragging, focused;
    private int x,y,w,step;
    OffsetScreen(GuiScreen parent) { this.parent=parent; }
    @Override public void initGui() {
        buttonList.clear(); actions.clear(); sliders.clear(); dragging=focused=null;
        w=Math.min(320,width-18); step=Math.min(22,(height-44)/9);
        x=(width-w)/2; y=(height-9*step)/2;
        OffsetLayout.build(editor,this,w);
    }
    @Override public void button(int dx,int row,int span,String label,OffsetLayout.Action action) {
        int id=buttonList.size();
        buttonList.add(new GuiButton(id,x+dx,y+row*step,span,step-2,fontRendererObj.trimStringToWidth(label,span-8)));
        actions.put(id,action);
    }
    @Override public void slider(int row,OffsetEditor.Knob axis) {
        int id=buttonList.size();sliders.put(id,axis);
        buttonList.add(new GuiButton(id,x,y+row*step,w,step-2,""));
    }
    @Override protected void actionPerformed(GuiButton btn) {
        if(sliders.containsKey(btn.id)) { dragging=focused=btn; return; }
        try { actions.get(btn.id).run(); } catch(IOException | SecurityException ex) { editor.status="Error: "+ex.getMessage(); }
        if(mc.currentScreen==this)initGui();
    }
    private void updateSlider(int mx) {
        if(dragging!=null) {
            OffsetEditor.Knob k=sliders.get(dragging.id);
            k.set(k.min+Math.round(Math.max(0f,Math.min(1f,(mx-x-4)/(float)(w-8)))*(k.max-k.min)));
        }
    }
    @Override protected void mouseClicked(int mx,int my,int key) throws IOException { super.mouseClicked(mx,my,key);updateSlider(mx); }
    @Override protected void mouseClickMove(int mx,int my,int key,long elapsed) { updateSlider(mx); }
    @Override protected void mouseReleased(int mx,int my,int key) { dragging=null;super.mouseReleased(mx,my,key); }
    @Override protected void keyTyped(char c,int key) throws IOException {
        if(key==Keyboard.KEY_ESCAPE) close();
        else if (focused != null && (c == '.' || c == ',') && editor.decimalPoint(sliders.get(focused.id))) return;
        else if(focused!=null && c>='0' && c<='9') editor.typeDigit(sliders.get(focused.id),c-'0');
        else if(focused!=null && (key==Keyboard.KEY_LEFT || key==Keyboard.KEY_RIGHT)) {
            OffsetEditor.Knob a=sliders.get(focused.id);
            a.set(Math.max(a.min,Math.min(a.max,a.get()+(key==Keyboard.KEY_LEFT?-1:1))));
        } else super.keyTyped(c,key);
    }
    @Override public void drawScreen(int mx,int my,float dt) {
        drawDefaultBackground();drawRect(x-5,y-17,x+w+5,y+step*9+19,0xff17171a);
        String title = editor.title();
        drawCenteredString(fontRendererObj,fontRendererObj.trimStringToWidth(title,w),width/2,y-13,0xffffff);
        drawCenteredString(fontRendererObj,fontRendererObj.trimStringToWidth(editor.status,w),width/2,y+9*step+3,0xdddddd);
        for(GuiButton btn:buttonList) if(sliders.containsKey(btn.id)) {
            OffsetEditor.Knob a=sliders.get(btn.id);btn.displayString=a.caption(a.get());
        }
        super.drawScreen(mx,my,dt);
        for(GuiButton btn:buttonList) if(sliders.containsKey(btn.id)) {
            OffsetEditor.Knob k=sliders.get(btn.id);
            int px=x+4+(k.get()-k.min)*(w-8)/(k.max-k.min);
            int py=btn.yPosition+btn.height-3;
            drawRect(x+4,py,x+w-4,py+1,0xff757575);drawRect(px-2,py-2,px+2,py+2,0xffffffff);
        }
    }
    @Override public void close() { mc.displayGuiScreen(parent); }
}
