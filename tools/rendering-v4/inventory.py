#!/usr/bin/env python3
"""Static call-site inventory, not a frame trace; output contains only paths and line numbers."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[2]
patterns={
 'spring constructor':r'\bSpringAnimation\s*\(', 'timeline constructor':r'\b(?:ValueAnimator|ObjectAnimator)\s*\.\s*(?:of\w+|\w+\s*\()',
 'native view animator':r'\.\s*animate\s*\(', 'frame scheduling':r'\b(?:Choreographer|postOnAnimation|postFrameCallback|removeFrameCallback)\b',
 'pre-draw / frame commit':r'\b(?:OnPreDrawListener|addOnPreDrawListener|registerFrameCommitCallback|postVisualStateCallback)\b',
 'affine / pull':r'\b(?:LiveAffineCoordinates|updatePull|animationMatrix|setAnimationMatrix|transformMatrixToGlobal)\b',
 'surface selection':r'\b(?:liveAffine|layeredBackdrop|createMenuBackdrop|AddressGlassView|MenuGlassBackdropView|LocalGlassLens)\b',
 'optics / effect':r'\b(?:RuntimeShader\s*\(|createRuntimeShaderEffect|setRenderEffect|setFloatUniform)\b',
 'blur hold / frame-rate':r'\b(?:BlurSync|boostFrameRate|releaseFrameRate|setRequestedFrameRate)\b',
 'delayed callback':r'\b(?:postDelayed|removeCallbacks|postAtTime)\b',
 'capture / bitmap':r'\b(?:PixelCopy|createBitmap|captureThumbnail|requestCapture|captureTexture)\b',
}
files=sorted(p for p in (root/'app/src/main').rglob('*') if p.suffix in {'.kt','.java','.xml'} and p.is_file())
print('# V4 static inventory\n\nRegex candidates include imports, declarations, and comments; review call sites manually. External dependencies and runtime frequencies are not counted.')
for label,pattern in patterns.items():
 hits=[]
 for p in files:
  lines=[str(i) for i,line in enumerate(p.read_text(errors='replace').splitlines(),1) if re.search(pattern,line)]
  if lines: hits.append((p.relative_to(root).as_posix(),lines))
 print(f'\n## {label}: {sum(len(x[1]) for x in hits)} matching lines, {len(hits)} files\n')
 for p,lines in hits: print(f'- `{p}`: '+', '.join(lines))
