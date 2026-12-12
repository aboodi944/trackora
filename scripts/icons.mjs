import fs from 'fs';
import path from 'path';
import sharp from 'sharp';

const svgBuffer = Buffer.from(`
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32" width="512" height="512">
  <rect width="32" height="32" fill="#0B57D0"/>
  <rect x="6.5" y="7.5" width="16.5" height="3.2" rx="1.2" fill="#FFFFFF"/>
  <rect x="12.6" y="12.2" width="2.1" height="12.5" rx="1" fill="#FFFFFF"/>
  <rect x="16" y="12.2" width="2.9" height="12.5" rx="1" fill="#FFFFFF"/>
  <path d="M21 5.5H25Q26.5,5.5 26.5,7V11" stroke="#22D3EE" stroke-width="2.3" stroke-linecap="round" fill="none"/>
</svg>
`.trim());

async function generate() {
  console.log('Generating true PNG icons using sharp...');

  const publicDir = path.resolve('public');
  if (!fs.existsSync(publicDir)) fs.mkdirSync(publicDir, { recursive: true });

  await sharp(svgBuffer).resize(512, 512).png().toFile(path.join(publicDir, 'trackora-play-512.png'));
  await sharp(svgBuffer).resize(512, 512).png().toFile(path.join(publicDir, 'pwa-512x512.png'));
  await sharp(svgBuffer).resize(512, 512).png().toFile(path.join(publicDir, 'pwa-192x192.png'));
  await sharp(svgBuffer).resize(512, 512).png().toFile(path.join(publicDir, 'pwa-maskable-512x512.png'));
  await sharp(svgBuffer).resize(180, 180).png().toFile(path.join(publicDir, 'apple-touch-icon.png'));

  const mipmaps = [
    { dir: 'mipmap-mdpi', size: 48 },
    { dir: 'mipmap-hdpi', size: 72 },
    { dir: 'mipmap-xhdpi', size: 96 },
    { dir: 'mipmap-xxhdpi', size: 144 },
    { dir: 'mipmap-xxxhdpi', size: 192 },
  ];

  for (const m of mipmaps) {
    const resDir = path.resolve(`android/app/src/main/res/${m.dir}`);
    if (!fs.existsSync(resDir)) fs.mkdirSync(resDir, { recursive: true });

    const pngBuffer = await sharp(svgBuffer).resize(m.size, m.size).png().toBuffer();
    fs.writeFileSync(path.join(resDir, 'ic_launcher.png'), pngBuffer);
    fs.writeFileSync(path.join(resDir, 'ic_launcher_round.png'), pngBuffer);
    fs.writeFileSync(path.join(resDir, 'ic_launcher_foreground.png'), pngBuffer);
  }

  console.log('Icon generation complete!');
}

generate().catch(err => {
  console.error('Error generating icons:', err);
  process.exit(1);
});
