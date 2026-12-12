from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'
def read(name): return (ROOT / (name + '.kt')).read_text()
class MinimalUI(unittest.TestCase):
    def test_collapsed_and_toggle(self):
        s=read('InlineHelp')
        self.assertIn('detail.visibility = View.GONE',s)
        self.assertIn('if (expanded) View.VISIBLE else View.GONE',s)
        self.assertIn('isSelected = expanded',s)
    def test_independent_touch(self):
        s=read('InlineHelp')
        self.assertIn('addView(row, LinearLayout.LayoutParams(0, rowHeight, 1f))',s)
        self.assertIn('addView(toggle, LinearLayout.LayoutParams(-2, -2))',s)
        self.assertIn('minWidth = size',s)
        self.assertIn('minHeight = size',s)
        self.assertIn('48 * resources.displayMetrics.density',s)
        self.assertIn('contentDescription',s)
    def test_theme_palette(self):
        self.assertIn('GlassSystem.setGlassTextPalette(this, secondary = true)',read('InlineHelp'))
    def test_menu(self):
        s=read('MenuController')
        for x in ('InlineHelp.wrap(recoveryButton', 'InlineHelp.wrap(row, title', 'detail = if (autofillLabel == null)', 'detail = "Chỉ những web'):
            self.assertIn(x,s)
        self.assertNotIn('p.body.addView(autofillHint)',s)
        self.assertNotIn('p.body.addView(darkHint)',s)
    def test_notify(self):
        s=read('NotifyMeSheetController')
        self.assertIn('InlineHelp.wrap(r, title, label(detail',s)
        self.assertIn('InlineHelp.wrap(r, "Chu kỳ kiểm tra"',s)
        self.assertIn('secure = true',s)
        self.assertIn('Cho phép gửi dữ liệu trang cần thiết đến Cloudflare AI',s)
    def test_lingua(self):
        s=read('LinguaSenseSheetController')
        self.assertIn('InlineHelp.wrap(modelTitle',s)
        self.assertIn('InlineHelp.wrap(run',s)
        self.assertIn('status.visibility = if (s.isNullOrBlank()) View.GONE else View.VISIBLE',s)
        self.assertIn('owner.confirm("Xóa model',s)
    def test_privacy_and_downloads(self):
        s=read('BrowserToolsController')
        for row in ('summary','filterRow','youtubeRow','linkRow','siteRow','lockRow'):
            self.assertIn('InlineHelp.wrap('+row+',',s)
        self.assertIn('Không mã hóa ảnh xem trước tab',s)
        self.assertIn('Lưu trữ gặp lỗi.',s)
        self.assertIn('title = "Xóa tất cả cookie?"',s)
    def test_livesense_warnings(self):
        s=read('FootballSheetController')
        self.assertIn('InlineHelp.wrap(bannerTitle',s)
        self.assertIn('InlineHelp.wrap(liveTitle',s)
        self.assertIn('card.addView(text(liveText, 12f, BREAK_ORANGE))',s)
if __name__ == '__main__': unittest.main(verbosity=2)
