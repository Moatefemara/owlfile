import com.owlfile.app.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files as JFiles

/** Walks through every screen and keeps a picture of each. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [36], qualifiers = "ar-rEG-w411dp-h891dp-xhdpi", shadows = [AllFiles::class, RealOs::class])
class Tour {
    private val home = JFiles.createTempDirectory("phone").toFile()
    private fun fill() { fun f(p: String, n: Int, days: Int = 0) { val x = File(home, p); x.parentFile!!.mkdirs(); x.writeBytes(ByteArray(n) { (it * 31).toByte() }); x.setLastModified(System.currentTimeMillis() - days * 86400_000L) }
        for (d in listOf("Download", "DCIM/Camera", "Documents", "Music", "Movies", "Android/data", "مشروع العمارة/لوحات", "مشروع العمارة/حصر", "صور الفرح")) File(home, d).mkdirs()
        f("عقد التوريد.pdf", 400_000, 1); f("حصر الحديد - الدور الرابع.xlsx", 88_000, 2); f("Plan (1).dxf", 2_400_000, 9); f("notes.txt", 0); File(home, "notes.txt").writeText("ملاحظات الموقع\nسطر تاني\nEnglish line"); f("backup.zip", 5_000_000, 40); f("OWLFILE-1.0.apk", 9_000_000, 3); f("محضر استلام.docx", 45_000, 5); f("اجتماع.m4a", 3_000_000, 6); f("Download/a.bin", 1_000_000); f("مشروع العمارة/لوحات/لوحة 1.dwg", 700_000); f("مشروع العمارة/لوحات/لوحة 10.dwg", 700_000); f("مشروع العمارة/لوحات/لوحة 2.dwg", 700_000) }
    @Test fun walk() { fill(); val h = Hand(home); h.open(); h.idle(300); h.shot("00-splash"); h.idle(2600); h.shot("01-home"); h.tap("ملفاتي"); h.idle(700); h.shot("02-files"); h.a.files.now().list.mode(3); h.idle(120); h.shot("03-morph"); h.idle(600); h.shot("04-grid"); h.a.files.now().list.mode(1); h.idle(500)
        h.file("مشروع العمارة"); h.idle(500); h.shot("05-inside"); h.back(); val (x, y) = h.at("عقد التوريد.pdf"); h.drag(x, y, x, y + 200, hold = 600); h.shot("06-picked"); h.tap("المزيد"); h.idle(400); h.shot("07-menu"); h.back(); h.back(); h.tap("الأدوات"); h.idle(500); h.shot("08-tools") ; h.away() }
    @Test fun more() { fill(); val h = Hand(home); h.open(); h.idle(2600); h.tap("ملفاتي"); val (x, y) = h.at("عقد التوريد.pdf"); h.drag(x, y, x, y - 230, hold = 600); h.shot("10-picked"); h.tap("نسخ"); h.idle(500); h.shot("11-shelf"); h.file("صور الفرح"); h.tap("انسخ هنا"); h.done(); h.idle(700); h.shot("12-copied"); h.tap("تراجع"); h.done(); h.idle(500); h.shot("13-undone"); h.back()
        val (p, q) = h.at("backup.zip"); h.drag(p, q, p - 500, q, lift = false); h.shot("14-push"); h.touch(android.view.MotionEvent.ACTION_UP, p - 500, q); h.idle(700); h.done(); h.idle(400); h.shot("15-binned"); h.away() }
    @Test fun carry() { fill(); val h = Hand(home); h.open(); h.idle(2600); h.tap("ملفاتي"); val (x, y) = h.at("notes.txt"); h.touchAt(x, y, 600); h.shot("16-one"); val (fx, fy) = h.at("صور الفرح"); h.drag(x, y, fx, fy, hold = 600, lift = false); h.idle(300); h.shot("17-carry"); h.touch(android.view.MotionEvent.ACTION_UP, fx, fy); h.idle(500); h.shot("18-drop"); h.tap("انقل هنا"); h.done(); h.idle(500); check(File(home, "صور الفرح/notes.txt").exists()); h.shot("19-moved")
        h.tap("الأدوات"); h.tap("السلة"); h.idle(500); h.shot("20-bin"); h.back(); h.tap("المساحة راحت فين"); h.idle(1500); h.shot("21-rings"); h.back(); h.tap("أكبر الملفات"); h.idle(700); h.shot("22-big"); h.back(); h.tap("الملفات المتكررة"); h.idle(900); h.shot("23-twins"); h.back(); h.away() }
    @Test fun pages() { fill(); val h = Hand(home); h.open(); h.idle(2600); h.tap("بحث"); h.idle(400); h.type("لوحه"); h.idle(1500); h.shot("30-find"); h.back(); h.tap("الأدوات"); h.tap("الإعدادات"); h.idle(500); h.shot("31-set"); h.back(); h.tap("أجهزة الشبكة"); h.idle(400); h.shot("32-net"); h.tap("ضيف جهاز"); h.idle(500); h.shot("33-form"); h.back(); h.back(); h.tap("افتح ملفاتك"); h.idle(500); h.shot("34-lend"); h.back(); h.tap("الخزنة"); h.idle(600); h.shot("35-vault"); h.back(); h.tap("التطبيقات"); h.idle(500); h.shot("36-apps"); h.back(); h.tap("ملفاتي"); h.file("notes.txt"); h.idle(700); h.shot("37-text"); h.back(); h.tap("جديد"); h.idle(400); h.shot("38-new"); h.tap("فولدر"); h.idle(400); h.shot("39-name"); h.away() }
    /** Another look right behind the first one, as when a file changes in a folder that is just opening. */
    @Test fun twice() { fill(); val h = Hand(home); h.open(); h.idle(2600); h.tap("ملفاتي"); h.at("notes.txt"); val p = h.a.files.pane; p.go(com.owlfile.core.Loc(Places.phone, home.path + "/مشروع العمارة")); p.load(false); h.idle(1500); Assert.assertEquals(listOf("حصر", "لوحات"), h.list.items.map { (it as com.owlfile.core.Node).name }); Assert.assertEquals(0, h.list.scroll) }
    /** Work that is over before Android has started the service for it. Stopping there closes the whole app. */
    @Test fun quick() { fill(); val h = Hand(home); h.open(); h.idle(600); val c = org.robolectric.Robolectric.buildService(Worker::class.java).create(); val s = org.robolectric.Shadows.shadowOf(c.get()); Worker.refresh(); Assert.assertFalse("stopped before its start", s.isStoppedBySelf)
        c.startCommand(0, 7); Assert.assertTrue(s.isStoppedBySelf); Assert.assertEquals(7, s.stopSelfId); c.destroy() }
    /** The buttons under a selection work on all of it, however it grew. */
    @Test fun several() { fill(); val h = Hand(home); h.open(); h.idle(2600); h.tap("ملفاتي"); val (x, y) = h.at("notes.txt"); h.touchAt(x, y, 600); h.file("backup.zip"); h.file("Plan (1).dxf"); h.tap("للسلة"); h.done(); h.idle(600); for (n in listOf("notes.txt", "backup.zip", "Plan (1).dxf")) Assert.assertFalse("$n should be in the bin", File(home, n).exists()); Assert.assertTrue(File(home, "عقد التوريد.pdf").exists())
        h.tap("تراجع"); h.done(); h.idle(600); for (n in listOf("notes.txt", "backup.zip", "Plan (1).dxf")) Assert.assertTrue("$n should be back", File(home, n).exists())
        val (p, q) = h.at("notes.txt"); h.touchAt(p, q, 600); h.file("backup.zip"); h.file("notes.txt"); h.file("Plan (1).dxf"); h.tap("نقل"); h.idle(500); h.file("صور الفرح"); h.tap("انقل هنا"); h.done(); h.idle(600); Assert.assertEquals(setOf("Plan (1).dxf", "backup.zip"), File(home, "صور الفرح").list()!!.toSet()); Assert.assertTrue(File(home, "notes.txt").exists()); h.away() }
}
