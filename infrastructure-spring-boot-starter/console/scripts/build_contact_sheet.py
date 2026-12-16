#!/usr/bin/env python3
"""设计评审联系表合成器（Pillow）。

由 build-design-review-sheet.mjs 生成 spec 后调用：把 24 张截图按「面 × 视口 × 亮暗」
拼成一张可整屏浏览的联系表，并把每格标题画在图上。

为什么用 Python/Pillow 而不是 node：仓里 Node 侧零依赖是硬纪律（CI 不需要 npm install），
而 Pillow 是 本地 Python 运行时自带的；缺失时上层只跳过合成，不影响索引与几何断言。
"""
import json
import os
import sys

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError:  # 环境没有 Pillow：静默跳过（不阻断评审流程）
    print('（未安装 Pillow：跳过联系表合成）')
    sys.exit(0)


def load_font(size):
    for candidate in (
        r'C:\Windows\Fonts\msyh.ttc',
        r'C:\Windows\Fonts\segoeui.ttf',
        '/System/Library/Fonts/PingFang.ttc',
        '/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc',
    ):
        if os.path.exists(candidate):
            try:
                return ImageFont.truetype(candidate, size)
            except OSError:
                continue
    return ImageFont.load_default()


def main(spec_path, out_dir):
    with open(spec_path, encoding='utf-8') as handle:
        spec = json.load(handle)

    sheet = spec['sheet']
    canvas = Image.new('RGB', (sheet['width'], sheet['height']), sheet['background'])
    draw = ImageDraw.Draw(canvas)
    font = load_font(spec['header']['fontSize'])

    missing = []
    for cell in spec['cells']:
        if not os.path.exists(cell['file']):
            missing.append(cell['file'])
            continue
        with Image.open(cell['file']) as source:
            frame = source.convert('RGB')
            frame.thumbnail((cell['width'], cell['height']))
            # 居中放置（不同视口的宽高比不同：1024×768 / 390×844）
            offset_x = cell['x'] + (cell['width'] - frame.width) // 2
            offset_y = cell['y'] + (cell['height'] - frame.height) // 2
            canvas.paste(frame, (offset_x, offset_y))
            # 1px 描边：让相邻截图的边缘在白底上可辨
            draw.rectangle(
                [offset_x - 1, offset_y - 1, offset_x + frame.width, offset_y + frame.height],
                outline=(38, 50, 56),
            )
        draw.text((cell['x'], cell['y'] - spec['header']['height'] + 4),
                  cell['label'], fill=spec['header']['color'], font=font)

    target = os.path.join(out_dir, 'contact-sheet.png')
    canvas.save(target)
    print(f'contact sheet: {target} ({sheet["width"]}x{sheet["height"]})')
    if missing:
        print(f'⚠ 缺图 {len(missing)} 张：' + ', '.join(os.path.basename(m) for m in missing))


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else '.')
