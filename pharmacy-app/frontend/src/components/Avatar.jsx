/** Profile picture, or a default person avatar when none was uploaded. */
export default function Avatar({ src, name = '', size = 32, className = '' }) {
  const style = { width: size, height: size, borderRadius: '50%', flex: 'none', display: 'block' };
  if (src) {
    return <img className={className} src={src} alt={name ? `${name} profile` : 'Profile'} style={{ ...style, objectFit: 'cover' }} />;
  }
  return (
    <svg className={className} viewBox="0 0 64 64" role="img" aria-label={name ? `${name} default avatar` : 'Default avatar'} style={style}>
      <rect width="64" height="64" fill="#d9eadf" />
      <circle cx="32" cy="25" r="11" fill="#0f6b45" />
      <path d="M10 64c2-14 12-21 22-21s20 7 22 21z" fill="#0f6b45" />
    </svg>
  );
}

/** Resizes a chosen image to a small square JPEG data URL (keeps uploads tiny). */
export function imageToAvatarDataUrl(file, size = 160) {
  return new Promise((resolve, reject) => {
    if (!file || !/^image\/(png|jpeg|webp)$/.test(file.type)) {
      reject(new Error('Choose a PNG, JPG or WebP image.'));
      return;
    }
    const url = URL.createObjectURL(file);
    const img = new Image();
    img.onload = () => {
      const side = Math.min(img.width, img.height);
      const canvas = document.createElement('canvas');
      canvas.width = size; canvas.height = size;
      canvas.getContext('2d').drawImage(img, (img.width - side) / 2, (img.height - side) / 2, side, side, 0, 0, size, size);
      URL.revokeObjectURL(url);
      resolve(canvas.toDataURL('image/jpeg', 0.85));
    };
    img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('That image could not be read.')); };
    img.src = url;
  });
}
