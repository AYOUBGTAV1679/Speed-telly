package dev.sprintbridge.client;

import dev.sprintbridge.client.credits.CreditPixels;
import java.io.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;

final class CreditArtwork {
    private static final String FINGERPRINT = "521a87af6fab8e4671747789cdc7a1a377b71534092c50fe4d00231a148040b4";
    private static ResourceLocation texture;
    private static boolean checked;
    private static InputStream resource(String name) throws IOException {
        InputStream in = CreditArtwork.class.getResourceAsStream("/dev/sprintbridge/credits/" + name);
        if (in == null) throw new IOException("Missing credit resource " + name);
        return in;
    }
    static boolean available() {
        if (checked) return texture != null;
        checked = true;
        try (InputStream key = resource("release.cer"); InputStream sig = resource("notice.sig")) {
            java.security.cert.Certificate signer = CertificateFactory.getInstance("X.509").generateCertificate(key);
            StringBuilder hash = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(signer.getEncoded()))
                hash.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (!FINGERPRINT.contentEquals(hash)) return false;
            byte[] pixels = CreditPixels.assemble();
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(signer.getPublicKey());
            verifier.update(pixels);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = sig.read(buf)) != -1) bytes.write(buf, 0, n);
            if (!verifier.verify(bytes.toByteArray())) return false;
            DynamicTexture image = new DynamicTexture(CreditPixels.WIDTH, CreditPixels.HEIGHT);
            int[] colors = image.getTextureData();
            for (int i=0;i<colors.length;i++) colors[i]=((pixels[i]&255)<<24)|0xffffff;
            image.updateDynamicTexture();
            texture = Minecraft.getMinecraft().getTextureManager().getDynamicTextureLocation("speed_telly_credits",image);
        } catch (GeneralSecurityException | IOException | RuntimeException ex) {
            LogManager.getLogger("SpeedTelly").warn("Could not verify signed credits",ex);
        }
        return texture != null;
    }
    static void draw(int x,int y,int width,int sourceY,int sourceWidth,int sourceHeight) {
        int h = Math.round(width*sourceHeight/(float)sourceWidth);
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        GlStateManager.color(1,1,1,1);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770,771,1,0);
        Gui.drawScaledCustomSizeModalRect(x-width/2,y,0,sourceY,sourceWidth,sourceHeight,width,h,CreditPixels.WIDTH,CreditPixels.HEIGHT);
        GlStateManager.disableBlend();
    }
}
