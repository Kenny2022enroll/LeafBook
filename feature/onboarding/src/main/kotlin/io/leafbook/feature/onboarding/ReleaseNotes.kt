package io.leafbook.feature.onboarding

/** A part of a release's notes: "新增", "修复", "变更". */
data class ReleaseSection(val title: String, val items: List<String>)

/** What one version of the app changed, as the reader is told after updating. */
data class Release(
    val versionName: String,
    val versionCode: Int,
    val sections: List<ReleaseSection>,
)

/**
 * The changes of every released version, newest first.
 *
 * This is what the "what's new" page is made of, so an entry belongs here at the same moment as
 * its line in `CHANGELOG.md`: the file is for people reading the repository, and this is for the
 * reader who has just updated and wants to know what is different. The wording is the same idea
 * in fewer words.
 */
object ReleaseNotes {
    val releases: List<Release> = listOf(
        Release(
            versionName = "0.2.0",
            versionCode = 2,
            sections = listOf(
                ReleaseSection(
                    "新增",
                    listOf(
                        "第一次打开时有几页介绍，顺便把字体、翻页和同步调好；以后更新，打开时先告诉你改了什么。",
                        "强调色随季节变色：春天是新叶的绿，夏天是深水的蓝，秋天是熟果的金，冬天是长夜的蓝灰。",
                        "开合书的动画随时可以打断：屏幕被碰到，封面立刻落到它该在的位置。",
                        "阅读设置新增“选句方式”：长按、双击、长按或双击，触摸层有问题的屏幕也能选句。",
                        "网页版：手机在局域网里当服务器，同一个 Wi-Fi 下的平板和电脑用浏览器就能读手机上的书，读到哪里会写回手机。",
                        "网页版多了一页书签：手机上的书签和网页上放的都列在一起，点一下就回到原处。",
                        "网页版有了一些过渡：侧栏滑出、换章淡入、书架上的书一本本出现。",
                        "同步设置里多了「云同步格式兼容」：打开后，同步目录里会多出一份别的阅读软件看得懂的书库目录和每本书的元数据。",
                    ),
                ),
                ReleaseSection(
                    "变更",
                    listOf(
                        "“笔记与书签”列出全书的划线，按章节排好；正在读的那一章有标记。",
                        "书里的注释不再盖住正文：它从页面底部占住一块地方，正文在剩下的空间里重排，仍停在原来读的那句；点一下页面即收起。",
                        "归档箱和另一台设备共享：在这边收起的书，共用同一个同步文件夹的另一边也在箱子里；取回来也一样。",
                        "书架上只留封面：书不再在下面另写一遍名字，名字就留在封面上。",
                    ),
                ),
                ReleaseSection(
                    "修复",
                    listOf(
                        "网页版不再把手机带崩：用浏览器打开网页时，手机上的应用不再退出去。",
                        "打开网页版时界面不再顿一下：准备工作挪到了旁边做。",
                        "网页版的配对码弹窗不再赖着不走：输对了就退开，码不对会说明并可以接着输。",
                        "网页版的划线不再互相顶掉：手机和网页同时改一本书时，两边的划线都留得住。",
                        "网页版的配对码不再认死大小写，手机上的码照着输入就能进。",
                        "网页版选中文字后的浮条不再乱跳：它跟着选中的第一个字走，划线时正文也不再挪动。",
                        "网页版多了一个行距的调节，和手机上的行距一样。",
                        "WebDAV 首次同步报错：地址没写协议时会先问普通连接，现在会换 HTTPS 再试一次并记住。",
                        "两台设备设置相同时，同步不再来回互相“更新”。",
                        "同步里有文件失败时，提示说出是哪个文件、为什么。",
                        "打开书更快：手指按下书封时就开始读文件，章名不再一章一章翻目录。",
                        "章节之间的翻页动画回来了。",
                        "长按不再被当成点击，也不再吃掉正常翻书；长按扩选时页面不会跟着翻过去。",
                        "归档箱不再消失：按分组筛选、搜书或选中书的时候，它照旧站在架末。",
                        "正式版不再把自己临时起的代号写进书架：此前换一个正式版就认不出上一版写下的书，网页版和同步也跟着对不上号。",
                        "正式版出问题时不再查不出所以然：出了错，过程会写进系统日志。",
                        "两台设备的阅读进度不再互相覆盖：以写得较晚的为准，另一台下次同步就拿到它。",
                        "网页版关上页面时读到的位置不再丢掉。",
                        "网页版不再把手机上读完的书变回没读完。",
                        "网页版和手机上的进度百分比现在是同一个数：两边都按字数算。",
                    ),
                ),
            ),
        ),
        Release(
            versionName = "0.1.0",
            versionCode = 1,
            sections = listOf(
                ReleaseSection(
                    "首次可用版本",
                    listOf(
                        "读 EPUB、TXT、FB2、Markdown 和 CBZ；自动排版，位置只记字符，换设备仍在同一句话上。",
                        "长按整句选中，八色划线、笔记、书签、目录、全书搜索、复制与分享。",
                        "书架、分组、归档、阅读统计和每日目标；用你自己的 WebDAV 同步进度与笔记。",
                    ),
                ),
            ),
        ),
    )

    /** The releases after [seenVersionCode], up to and including [currentVersionCode]. */
    fun between(seenVersionCode: Int, currentVersionCode: Int): List<Release> =
        releases.filter { it.versionCode > seenVersionCode && it.versionCode <= currentVersionCode }
}
