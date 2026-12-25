package dev.sprintbridge.client.credits;

import java.nio.ByteBuffer;
import java.util.Base64;

public final class CreditPixels {
    public static final int WIDTH = 720, SECTION = 158, HEIGHT = 630;

    public static final int HEADING_WIDTH = 444, HEADING_HEIGHT = 84;
    public static final int ROLE_Y = 400, ROLE_HEIGHT = 230;

    public static byte[] assemble() {
        byte[] alpha = new byte[WIDTH * HEIGHT];
        unpack(alpha, CreditInk00.data());
        unpack(alpha, CreditInk01.data());
        unpack(alpha, CreditInk02.data());
        unpack(alpha, CreditInk03.data());
        unpack(alpha, CreditInk04.data());
        unpack(alpha, CreditInk05.data());
        unpack(alpha, CreditInk06.data());
        unpack(alpha, CreditInk07.data());
        unpack(alpha, CreditInk08.data());
        unpack(alpha, CreditInk09.data());
        unpack(alpha, CreditInk10.data());
        unpack(alpha, CreditInk11.data());
        unpack(alpha, CreditInk12.data());
        unpack(alpha, CreditInk13.data());
        unpack(alpha, CreditInk14.data());
        unpack(alpha, CreditInk15.data());
        return alpha;
    }

    private static void unpack(byte[] alpha, String table) {
        ByteBuffer data = ByteBuffer.wrap(Base64.getDecoder().decode(table));
        while (data.hasRemaining()) {
            int point = data.getInt();
            alpha[point >>> 8] = (byte)point;
        }
    }

    private CreditPixels() {}
}
