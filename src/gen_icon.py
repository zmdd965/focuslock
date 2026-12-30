from PIL import Image, ImageDraw

S = 192
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

# 圆角深色底
d.rounded_rectangle([0, 0, S - 1, S - 1], radius=42, fill=(18, 20, 26, 255))

gold = (255, 212, 121, 255)

# 锁体
body = [58, 92, 134, 148]
d.rounded_rectangle(body, radius=14, fill=gold)

# 锁梁（圆弧）
d.arc([70, 44, 122, 104], start=180, end=360, fill=gold, width=13)

# 钥匙孔
d.ellipse([88, 108, 104, 124], fill=(18, 20, 26, 255))
d.polygon([(90, 120), (102, 120), (105, 140), (87, 140)], fill=(18, 20, 26, 255))

img.save(r"E:\dshOutPut\applock\res\drawable\ic_launcher.png")
print("icon ok", img.size)
