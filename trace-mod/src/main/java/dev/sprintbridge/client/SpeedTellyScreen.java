package dev.sprintbridge.client;

import java.io.File;
import java.io.IOException;
import java.util.List;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;

final class SpeedTellyScreen extends GuiScreen {
    private static final ResourceLocation CIRCLE = new ResourceLocation("sprintbridge", "textures/gui/circle.png");
    private final GuiScreen parent;
    private int page, selected, left, top, wide;
    private boolean dragging;
    private GuiTextField field;
    private PresetBook presets;
    private String status = "";

    SpeedTellyScreen(GuiScreen parent) { this.parent = parent; }
    static SpeedTellyScreen notice() { SpeedTellyScreen screen = new SpeedTellyScreen(null); screen.page=3; return screen; }

    @Override public void initGui() {
        buttonList.clear();
        wide = Math.min(292, width - 28);
        left = (width - wide) / 2;
        top = Math.max(2, (height - 196) / 2);
        int half = (wide - 4) / 2;
        field = null;
        dragging = false;
        if (page == 0) {
            button(0, 0, 46, half, "");
            button(1, half + 4, 46, half, "");
            button(2, 0, 69, wide, "");
            button(3, 0, 92, wide, "");
            field = new GuiTextField(0, fontRendererObj, left + wide - 40, top + 118, 38, 16);
            field.setMaxStringLength(3);
            field.setText(Integer.toString(SprintBridge.settings().turnWhilePlacing()));
            button(4, 0, 145, half, "Presets");
            button(5, half + 4, 145, half, "Credits");
        } else if (page == 1) {
            try {
                presets = new PresetBook(new File(mc.mcDataDir, "config/speed-telly-presets.json").toPath());
            } catch (IOException ex) { presets = null; status = ex.getMessage(); }
            field = new GuiTextField(1, fontRendererObj, left + 2, top + 78, wide - 4, 18);
            field.setMaxStringLength(40);
            button(6, 0, 49, half, "Previous");
            button(7, half + 4, 49, half, "Next");
            button(8, 0, 102, half, "Save current");
            button(9, half + 4, 102, half, "Rename selected");
            button(10, 0, 125, wide, "Apply selected");
        }
        button(11, 0, 172, wide, page == 0 ? "Done" : "Back");
    }

    private void button(int id, int x, int y, int w, String label) {
        buttonList.add(new GuiButton(id, left + x, top + y, w, 20, label));
    }

    private String selectedName() {
        if (presets == null) return null;
        List<String> names = presets.names();
        return names.isEmpty() ? null : names.get(Math.floorMod(selected, names.size()));
    }

    @Override protected void actionPerformed(GuiButton b) {
        switch (b.id) {
            case 0: SprintBridge.toggleTurnDirection(); break;
            case 1: mc.displayGuiScreen(new OffsetScreen(this)); break;
            case 2: SprintBridge.toggleBlockStacks(); break;
            case 3: SprintBridge.queueMiss(); break;
            case 4: case 5: page = b.id == 4 ? 1 : 2; status = ""; initGui(); break;
            case 6: case 7: selected += b.id == 6 ? -1 : 1; break;
            case 8: case 9: case 10:
                if (presets == null) break;
                String name = selectedName();
                try {
                    if (b.id == 8) {
                        presets.save(field.getText(), SprintBridge.settings());
                        selected = presets.names().indexOf(field.getText());
                    } else if (b.id == 9) presets.rename(name, field.getText());
                    else if (name != null) SprintBridge.applyPreset(presets.get(name));
                    status = b.id == 10 && name == null ? "No saved preset" : "Done";
                } catch (IOException | IllegalArgumentException ex) { status = ex.getMessage(); }
                break;
            case 11: closePage(); break;
        }
    }

    private void closePage() {
        if (page == 0 || page == 3) mc.displayGuiScreen(parent);
        else { page = 0; status = ""; initGui(); }
    }

    private void drag(int x) {
        int amount = Legacy.clamp(Math.round((x - left - 3) * 100f / (wide - 53)), 0, 100);
        SprintBridge.setPlacementTurnAmount(amount);
        field.setText(Integer.toString(amount));
    }

    @Override protected void mouseClicked(int x, int y, int key) throws IOException {
        if (field != null) field.mouseClicked(x, y, key);
        dragging = page == 0 && key == 0 && x >= left && x < left + wide - 46 && y >= top + 114 && y <= top + 138;
        if (dragging) drag(x);
        else super.mouseClicked(x, y, key);
    }
    @Override protected void mouseClickMove(int x, int y, int key, long elapsed) {
        if (dragging) drag(x);
    }
    @Override protected void mouseReleased(int x, int y, int key) {
        dragging = false;
        super.mouseReleased(x, y, key);
    }
    @Override protected void keyTyped(char ch, int key) throws IOException {
        if (key == Keyboard.KEY_ESCAPE) { closePage(); return; }
        if (field != null && field.isFocused()) {
            String before = field.getText();
            if (field.textboxKeyTyped(ch, key) && page == 0 && !field.getText().isEmpty()) {
                try {
                    int value = Integer.parseInt(field.getText());
                    if (value >= 0 && value <= 100) SprintBridge.setPlacementTurnAmount(value);
                    else field.setText(before);
                } catch (NumberFormatException ex) { field.setText(before); }
            }
        } else super.keyTyped(ch, key);
    }
    @Override public void updateScreen() { if (field != null) field.updateCursorCounter(); }
    private void roundedPanel(int x, int y, int w, int h, int r, int shade) {
        int color = 0xff000000 | shade * 0x010101;
        drawRect(x + r, y, x + w - r, y + h, color);
        drawRect(x, y + r, x + r, y + h - r, color);
        drawRect(x + w - r, y + r, x + w, y + h - r, color);
        mc.getTextureManager().bindTexture(CIRCLE);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        float tint = shade / 255f;
        GlStateManager.color(tint, tint, tint, 1);
        for (int corner = 0; corner < 4; corner++) {
            boolean right = (corner & 1) != 0, bottom = (corner & 2) != 0;
            drawScaledCustomSizeModalRect(right ? x + w - r : x, bottom ? y + h - r : y,
                    right ? 64 : 0, bottom ? 64 : 0, 64, 64, r, r, 128, 128);
        }
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.disableBlend();
    }

    @Override public void drawScreen(int x, int y, float partial) {
        drawDefaultBackground();
        roundedPanel(left - 8, top - 4, wide + 16, 202, 9, 244);
        roundedPanel(left - 7, top - 3, wide + 14, 200, 8, 8);
        if (page == 0 && CreditArtwork.available()) CreditArtwork.draw(width / 2, top + 1, 86, 0, 444, 84);
        else drawCenteredString(fontRendererObj, page == 0 ? "By DanielAtias" : page == 1 ? "Presets" : "Credits", width / 2, top + 4, 0xffffff);
        if (page == 0) {
            SprintBridge.Settings s = SprintBridge.settings();
            buttonList.get(0).displayString = "Place turn: " + (s.turnRight() ? "Right" : "Left");
            buttonList.get(1).displayString = "Offsets: " + (s.centered() ? "Center" : "Side");
            buttonList.get(2).displayString = "Block Stack Switcher: " + (s.changeBlocks() ? "On" : "Off");
            buttonList.get(3).displayString = SprintBridge.missQueued() ? "Next jump: miss queued" : "Queue one miss";
            drawCenteredString(fontRendererObj, "Last speed: " + SprintBridge.lastSpeed(), width / 2, top + 20, 0xeeeeee);
            String opener = "Last opener: " + SprintBridge.lastOpener();
            boolean clipped = fontRendererObj.getStringWidth(opener) > wide;
            String shown = clipped ? fontRendererObj.trimStringToWidth(opener, wide - fontRendererObj.getStringWidth("...")) + "..." : opener;
            drawCenteredString(fontRendererObj, shown, width / 2, top + 32, 0xeeeeee);
            drawString(fontRendererObj, "Extra last-block turn", left, top + 115, 0xffffff);
            int thumb = left + 3 + (wide - 53) * s.turnWhilePlacing() / 100;
            drawRect(left + 3, top + 131, left + wide - 50, top + 133, 0xff808080);
            drawRect(thumb - 2, top + 128, thumb + 3, top + 136, 0xffeeeeee);
        } else if (page == 1) {
            String name = selectedName();
            drawCenteredString(fontRendererObj, name == null ? "No saved presets" : name, width / 2, top + 30, 0xffffff);
            drawCenteredString(fontRendererObj, status, width / 2, top + 151, 0xffcccc);
        } else if (page == 3 && CreditArtwork.available()) {
            int w = Math.min(wide, 300);
            CreditArtwork.draw(width/2,top+22,w,84,720,158);
            CreditArtwork.draw(width/2,top+99,w,242,720,158);
        } else if (page == 2 && CreditArtwork.available()) {
            CreditArtwork.draw(width/2,top+51,Math.min(wide,270),400,720,230);
        } else {
            drawCenteredString(fontRendererObj, "Developer: DanielAtias", width / 2, top + 51, 0xffffff);
            drawCenteredString(fontRendererObj, "Playtester: GriGlow", width / 2, top + 74, 0xffffff);
            drawCenteredString(fontRendererObj, "Security guardian: aliaggah", width / 2, top + 97, 0xffffff);
        }
        if (field != null) field.drawTextBox();
        super.drawScreen(x, y, partial);
        if (page == 0 && x >= left && x < left + wide && y >= top + 31 && y < top + 42) {
            String opener = "Last opener: " + SprintBridge.lastOpener();
            if (fontRendererObj.getStringWidth(opener) > wide)
                drawHoveringText(fontRendererObj.listFormattedStringToWidth(opener, Math.min(wide, 180)), x, y);
        }
    }
}
