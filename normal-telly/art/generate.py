"""Bake the two-language credit card into reproducibly shuffled Java pixel tables."""
import base64
import hashlib
import random
import struct
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

project = Path(__file__).resolve().parents[1]
source = project / 'src/main/java/dev/sprintbridge/client/credits'
source.mkdir(parents=True, exist_ok=True)
author, *lines = (project / 'art/notice.txt').read_text(encoding='utf-8').splitlines()
assert len(lines) == 6
atlas = project / 'art/inputs'
row = next(line for line in (atlas / 'labels.txt').read_text().splitlines() if line.endswith(' By DanielAtias'))
x, y, heading_width, heading_height = map(int, row.split()[:4])
with Image.open(atlas / 'labels.png') as labels:
    heading = labels.convert('RGBA').crop((x, y, x + heading_width, y + heading_height)).getchannel('A')
width, section = 720, 158
font = str(project / 'art/inputs/nunito.ttf')
image = Image.new('L', (width, heading_height + 2 * section))
image.paste(heading)
draw = ImageDraw.Draw(image)
title, body = (ImageFont.truetype(font, size) for size in (41, 27))
for row, prefix in enumerate(('BY', 'POR')):
    top = heading_height + row * section
    draw.text((width // 2, top + 26), f'{prefix} {author.upper()}', font=title, anchor='mm', fill=255, stroke_width=1, stroke_fill=255)
    for offset, line in enumerate(lines[3*row:3*row+3]):
        assert draw.textlength(line, font=body) <= width - 20
        draw.text((width // 2, top + 70 + 32 * offset), line, font=body, anchor='mm', fill=223)

role_y = image.height
role_height = round(width * .32)
full = Image.new('L', (width, role_y + role_height))
full.paste(image)
draw = ImageDraw.Draw(full)
font_path = project / 'art/inputs/nunito.ttf'
role_font = ImageFont.truetype(str(font_path), round(width * .061))
for i, line in enumerate(('Developer: DanielAtias', 'Playtester: GriGlow', 'Security Guardian: aliaggah')):
    assert draw.textlength(line, font=role_font) < width - 20
    draw.text((width // 2, role_y + round((i + .5) * role_height / 3)), line, font=role_font, anchor='mm', fill=255)
image = full
height = image.height

mask = image.tobytes()
out = project / 'build/credit-art'
out.mkdir(parents=True, exist_ok=True)
(out / 'notice.alpha').write_bytes(mask)
pixels = [(i << 8) | alpha for i, alpha in enumerate(mask) if alpha]
random.Random(hashlib.sha256(mask).digest()).shuffle(pixels)
parts = 16
package = 'package dev.sprintbridge.client.credits;\n\n'
calls = []
for part in range(parts):
    name = f'CreditInk{part:02}'
    packed = b''.join(struct.pack('>I', point) for point in pixels[part::parts])
    encoded = base64.b64encode(packed).decode('ascii')
    assert len(encoded) < 65000
    shard = f'final class {name} {{\n    static String data() {{ return "{encoded}"; }}\n    private {name}() {{}}\n}}\n'
    (source / f'{name}.java').write_text(package + shard, encoding='ascii')
    calls.append(f'        unpack(alpha, {name}.data());')
dispatcher = f"""import java.nio.ByteBuffer;
import java.util.Base64;

public final class CreditPixels {{
    public static final int WIDTH = {width}, SECTION = {section}, HEIGHT = {height};

    public static final int HEADING_WIDTH = {heading_width}, HEADING_HEIGHT = {heading_height};
    public static final int ROLE_Y = {role_y}, ROLE_HEIGHT = {role_height};

    public static byte[] assemble() {{
        byte[] alpha = new byte[WIDTH * HEIGHT];
{chr(10).join(calls)}
        return alpha;
    }}

    private static void unpack(byte[] alpha, String table) {{
        ByteBuffer data = ByteBuffer.wrap(Base64.getDecoder().decode(table));
        while (data.hasRemaining()) {{
            int point = data.getInt();
            alpha[point >>> 8] = (byte)point;
        }}
    }}

    private CreditPixels() {{}}
}}
"""
(source / 'CreditPixels.java').write_text(package + dispatcher, encoding='ascii')
print(f'{len(pixels)} visible pixels across {parts} tables')
