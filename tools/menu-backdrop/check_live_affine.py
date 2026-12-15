"""CPU model and source guard; not Android rendering or performance evidence."""
import math
import unittest
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/com/example/webedge'
def source(n): return (SRC / (n + '.kt')).read_text()
def mul(a, b):
    return tuple(tuple(sum(a[i][k]*b[k][j] for k in range(3)) for j in range(3)) for i in range(3))
def chain(*ms):
    out = ((1.,0.,0.),(0.,1.,0.),(0.,0.,1.))
    for m in ms: out = mul(out,m)
    return out
def translate(x,y): return ((1,0,x),(0,1,y),(0,0,1))
def scale(x,y): return ((x,0,0),(0,y,0),(0,0,1))
def rotate(r): return ((math.cos(r),-math.sin(r),0),(math.sin(r),math.cos(r),0),(0,0,1))
def around(m,x,y): return chain(translate(x,y),m,translate(-x,-y))
def inverse(m):
    (a,b,x),(c,d,y),_ = m
    det = a*d-b*c
    return ((d/det,-b/det,(b*y-d*x)/det),(-c/det,a/det,(c*x-a*y)/det),(0,0,1))
def point(m,x,y): return tuple(row[0]*x+row[1]*y+row[2] for row in m[:2])

class AffineTest(unittest.TestCase):
    def test_eight_directions_rebound_rotation_and_nested_host(self):
        cases=0
        for orientation in (0, math.pi/2):
            root = chain(translate(17,31),rotate(orientation))
            target = chain(root,translate(9,13),scale(.95,1.02))
            for degrees in range(0,360,45):
                a = math.radians(degrees)
                for fraction in (.5,1,-.1068,0):
                    x,y = 36*fraction*math.cos(a),36*fraction*math.sin(a)
                    w,h=260,232
                    pull=chain(translate(.75*x,.75*y),around(scale(1+abs(x)*.35/w,1+abs(y)*.35/h),w/2,h/2),around(((1,x/h,0),(y/w,1,0),(0,0,1)),w/2,h/2))
                    glass=chain(root,translate(34,72),pull,around(scale(1.12,1.12),w/2,h/2),translate(11,7),translate(4,6))
                    sampler=chain(inverse(glass),target)
                    for p in ((0,0),(128,116),(221,203)):
                        actual=point(chain(glass,sampler),*p)
                        expected=point(target,*p)
                        for u,v in zip(actual,expected): self.assertAlmostEqual(u,v,places=8)
                    cases+=1
        self.assertEqual(cases,64)
    def test_bridge_and_opt_in(self):
        e=source('ElasticPull'); a=source('AddressGlassView'); f=source('GlassSystem'); c=source('LiveAffineCoordinates')
        self.assertIn('LiveAffineCoordinates.publish(view, null)\n                view.setAnimationMatrix(null)',e)
        self.assertIn('LiveAffineCoordinates.publish(view, matrix)\n            view.setAnimationMatrix(matrix)',e)
        self.assertIn('appendChild(out, view, parent, active[view])',c)
        edge = c.split('fun appendChild(',1)[1].split('fun mapBetweenGlobals(',1)[0]
        self.assertLess(edge.index('out.preTranslate('), edge.index('out.preConcat(drawTimePull)'))
        self.assertLess(edge.index('out.preConcat(drawTimePull)'), edge.index('out.preConcat(child.matrix)'))
        relative = c.split('fun mapBetweenGlobals(',1)[1]
        self.assertLess(relative.index('destinationGlobal.invert(inverseDestination)'),
                        relative.index('sourceToDestination.setConcat(inverseDestination, sourceGlobal)'))
        self.assertIn('LiveAffineCoordinates.mapBetweenGlobals(targetGlobal, glassGlobal, inverse, targetToGlass)',a)
        self.assertIn('sampler.setupWith(rootView, samplerScale, false)',a)
        self.assertIn('if (layeredBackdrop) 1f else 4f',f)
        self.assertIn('layeredBackdrop = layeredBackdrop, liveAffine = true',source('ContextMenuController'))
        self.assertIn('addGlassLayer(rail, GlassSystem.Preset.TOOLBAR_BUTTON, liveAffine = false)',source('ToolbarController'))
        for name in ('AddressGlassView','LiveAffineCoordinates'):
            for forbidden in ('Bitmap.createBitmap','PixelCopy','ImageReader','drawToBitmap','HardwareRenderer'):
                self.assertNotIn(forbidden,source(name))
if __name__=='__main__': unittest.main(verbosity=2)
