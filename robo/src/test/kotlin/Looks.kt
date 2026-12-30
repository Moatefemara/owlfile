import com.owlfile.app.*
import com.owlfile.core.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files as JFiles

/** The same screens in other shapes: light, on its side, large letters, English, and the questions that work can ask. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [36], qualifiers = "ar-rEG-w411dp-h891dp-xhdpi", shadows = [AllFiles::class])
class Looks {
    private val home = JFiles.createTempDirectory("phone").toFile().also { File("/tmp/samples").copyRecursively(it, true); File("/tmp/samples").walk().forEach { f -> File(it, f.relativeTo(File("/tmp/samples")).path).setLastModified(f.lastModified()) } }
    @Test fun light() { Opt.theme = 2; val h = Hand(home); h.open(); h.idle(2600); h.shot("40-l-home"); h.tap("ملفاتي"); h.idle(700); h.file("DCIM"); h.file("Camera"); h.idle(1500); h.a.files.now().list.mode(3); h.idle(1500); h.shot("41-l-grid"); val (x, y) = h.at("IMG_20261210_091040.jpg"); h.touchAt(x, y, 700); h.shot("42-l-pick"); h.tap("المزيد"); h.idle(500); h.shot("43-l-menu"); h.tap("التفاصيل"); h.idle(700); h.shot("44-l-about"); h.away() }
    @Test @Config(qualifiers = "ar-rEG-w891dp-h411dp-land-xhdpi") fun side() { val h = Hand(home); h.open(); h.idle(2600); h.shot("45-s-home"); h.tap("ملفاتي"); h.idle(900); h.shot("46-s-two"); h.away() }
    @Test fun clash() { File(home, "ب").mkdirs(); File(home, "ب/1.txt").writeText("old"); File(home, "Documents/1.txt").writeText("newer one"); val h = Hand(home); h.open(); h.idle(2600); val r = Jobs.transfer(listOf(Loc(Places.phone, File(home, "Documents/1.txt").path)), Loc(Places.phone, File(home, "ب").path), false); h.wait("في ملف بنفس الاسم"); h.idle(500); h.shot("47-clash"); h.tap("بدّل القديم"); h.done(); check(File(home, "ب/1.txt").readText() == "newer one"); h.idle(500); h.shot("48-after"); h.tap("تراجع"); h.done(); check(File(home, "ب/1.txt").readText() == "old"); h.away() }
    @Test @Config(qualifiers = "en-rGB-w360dp-h640dp-xhdpi") fun small() { App.arabic = false; org.robolectric.RuntimeEnvironment.setFontScale(1.4f); val h = Hand(home); h.open(); h.idle(2600); h.shot("50-e-home"); h.tap("Files"); h.idle(700); h.shot("51-e-files"); h.tap("Tools"); h.idle(500); h.shot("52-e-tools"); h.tap("Settings"); h.idle(500); h.shot("53-e-set"); h.away() }
    @Test fun views() { val h = Hand(home); h.open(); h.idle(2600); h.tap("ملفاتي"); h.idle(500); h.file("DCIM"); h.file("Camera"); h.idle(900); h.file("IMG_20261210_091040.jpg"); h.idle(1500); h.shot("54-pic"); h.back(); h.idle(400); h.shot("55-list"); h.a.files.now().list.mode(4); h.idle(1200); h.shot("56-big"); h.tap("الاسم"); h.idle(500); h.shot("57-sort"); h.away() }
}

/** Every way to look at files, and every thing a held file can do. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [36], qualifiers = "ar-rEG-w411dp-h891dp-xhdpi", shadows = [AllFiles::class])
class Ways {
    private val home = JFiles.createTempDirectory("phone").toFile().also { File("/tmp/samples").copyRecursively(it, true); File("/tmp/samples").walk().forEach { f -> File(it, f.relativeTo(File("/tmp/samples")).path).setLastModified(f.lastModified()) } }
    @Test fun all() { val h = Hand(home); h.open(); h.idle(1600); h.tap("ملفاتي"); h.idle(500); h.shot("60-root"); val p = h.a.files.now(); h.tap("طريقة العرض"); h.idle(500); h.shot("61-look"); h.tap("جدول"); h.idle(500); h.back(); h.shot("62-table"); h.tap("طريقة العرض"); h.tap("شجرة"); h.back(); h.idle(300)
        val n = p.list.items.first { it is Node && it.name == "DCIM" } as Node; p.unfold(n); h.idle(600); p.unfold(p.list.items.first { it is Node && it.name == "Camera" } as Node); h.idle(700); h.shot("63-tree"); h.tap("طريقة العرض"); h.tap("بالنوع"); h.tap("مربعات"); h.back(); h.idle(500); h.shot("64-groups")
        h.tap("طريقة العرض"); h.tap("من غير"); h.tap("قايمة"); h.back(); h.file("DCIM"); h.file("Camera"); h.idle(1300); check(p.list.mode == FilesView.SQUARE) { "pictures open as ${p.list.mode}" }; h.shot("65-auto"); p.list.mode(FilesView.WALL); h.idle(1300); h.shot("66-wall"); check(Look.own(p.loc)?.mode == FilesView.WALL); p.list.mode(FilesView.CARDS); h.idle(1200); h.shot("67-cards"); p.list.mode(FilesView.COMPACT); h.idle(900); h.shot("68-compact")
        h.back(); h.back(); h.idle(400); check(p.list.mode == FilesView.LIST) { "the rest changed to ${p.list.mode}" }; h.away() }
    @Test fun peek() { val h = Hand(home); h.open(); h.idle(1600); h.tap("ملفاتي"); h.file("DCIM"); h.file("Camera"); h.idle(1300); val (x, y) = h.at("IMG_20261210_091040.jpg"); h.touch(0, x, y); h.idle(1500); h.shot("70-peek"); check(h.a.glance != null); h.touch(2, x - 150, y); h.idle(500); h.shot("71-next"); h.touch(1, x - 150, y); h.idle(600); h.shot("72-stay"); h.back(); check(h.a.glance == null); check(h.a.files.now().list.picked.isEmpty())
        h.touchAt(x, y, 700); h.shot("73-pick"); check(h.a.files.now().list.picked.size == 1); h.tap("كل اللي من نفس النوع"); h.idle(300); check(h.a.files.now().list.picked.size > 5); h.away() }
}
