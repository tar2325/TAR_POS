const MAX_SOURCE_BYTES = 15 * 1024 * 1024; // Accept high-res mobile camera photos up to 15 MB
const MAX_DIMENSION = 800; // Resize longest edge to max 800px for crisp POS display & fast save
const JPEG_QUALITY = 0.8;
const MAX_DATA_URL_LENGTH = 450_000;

export function readImageFile(file: File): Promise<string> {
  if (!file.type || !file.type.startsWith('image/')) {
    return Promise.reject(new Error('รองรับเฉพาะไฟล์รูปภาพเท่านั้น'));
  }

  if (file.size > MAX_SOURCE_BYTES) {
    return Promise.reject(new Error('ขนาดไฟล์ต้นฉบับต้องไม่เกิน 15 MB'));
  }

  return readAsDataUrl(file).then((rawDataUrl) => compressImageDataUrl(rawDataUrl));
}

function readAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        resolve(reader.result);
        return;
      }
      reject(new Error('อ่านไฟล์รูปไม่สำเร็จ'));
    };
    reader.onerror = () => reject(new Error('อ่านไฟล์รูปไม่สำเร็จ'));
    reader.readAsDataURL(file);
  });
}

function compressImageDataUrl(rawDataUrl: string): Promise<string> {
  if (typeof document === 'undefined' || typeof Image === 'undefined') {
    return Promise.resolve(rawDataUrl);
  }

  return new Promise((resolve) => {
    const img = new Image();
    img.onload = () => {
      const origW = img.naturalWidth || img.width;
      const origH = img.naturalHeight || img.height;
      if (!origW || !origH) {
        resolve(rawDataUrl);
        return;
      }

      const scale = Math.min(1, MAX_DIMENSION / Math.max(origW, origH));
      const targetW = Math.max(1, Math.round(origW * scale));
      const targetH = Math.max(1, Math.round(origH * scale));

      const canvas = document.createElement('canvas');
      canvas.width = targetW;
      canvas.height = targetH;
      const ctx = canvas.getContext('2d');
      if (!ctx) {
        resolve(rawDataUrl);
        return;
      }

      // Fill white background before drawing so transparent PNG/WebP convert cleanly to JPEG
      ctx.fillStyle = '#ffffff';
      ctx.fillRect(0, 0, targetW, targetH);
      ctx.drawImage(img, 0, 0, targetW, targetH);

      let compressed = canvas.toDataURL('image/jpeg', JPEG_QUALITY);
      if (compressed.length > MAX_DATA_URL_LENGTH) {
        compressed = canvas.toDataURL('image/jpeg', 0.65);
      }
      resolve(compressed);
    };
    img.onerror = () => resolve(rawDataUrl);
    img.src = rawDataUrl;
  });
}

export function estimateDataUrlKb(dataUrl: string | undefined): number | null {
  if (!dataUrl || !dataUrl.startsWith('data:image/')) {
    return null;
  }
  const base64Part = dataUrl.split(',')[1];
  if (!base64Part) return null;
  const bytes = Math.round((base64Part.length * 3) / 4);
  return Math.max(1, Math.round(bytes / 1024));
}
