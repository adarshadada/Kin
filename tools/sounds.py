import math, os, struct, wave

os.makedirs('app/src/main/res/raw', exist_ok=True)
for name, freq, secs in [('tap', 900, 0.04), ('close', 420, 0.09), ('done', 1200, 0.18)]:
    rate = 22050
    n = int(rate * secs)
    data = b''.join(struct.pack('<h', int(12000 * math.sin(2 * math.pi * freq * i / rate) * (1 - i / n) ** 2)) for i in range(n))
    with wave.open(f'app/src/main/res/raw/{name}.wav', 'wb') as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(rate)
        f.writeframes(data)
