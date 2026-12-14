package dev.civilization.testkit;

import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 自带 JUnit Platform 启动器，用来绕开 Gradle 的测试 worker。
 *
 * <p>为什么需要它：Gradle 8.x 的 Test worker 把 classpath 写进 {@code @argfile}（UTF-8），
 * 而 java 启动器按系统 ANSI 代码页解码 argfile。本项目位于中文目录下，
 * 于是路径被解码成乱码，所有测试类都 {@code ClassNotFoundException}。
 *
 * <p>这个 runner 由 {@code JavaExec} 任务直接启动，classpath 走普通命令行参数，没有任何编码陷阱。
 * 输出格式故意做成"人能看懂"：末尾一行 {@code RESULT tests=N failed=M}，方便脚本判定。
 */
public final class JUnitRunner {

    public static void main(String[] args) {
        String pkg = args.length > 0 ? args[0] : "dev.civilization";

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectPackage(pkg))
                .build();

        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        Launcher launcher = LauncherFactory.create();
        launcher.execute(request, listener);

        var summary = listener.getSummary();
        PrintWriter out = new PrintWriter(System.out, true);

        StringWriter failures = new StringWriter();
        summary.printFailuresTo(new PrintWriter(failures, true), 20);
        if (!failures.toString().isBlank()) {
            out.println();
            out.println("======== 失败详情 ========");
            out.println(failures);
        }

        out.printf("RESULT tests=%d passed=%d failed=%d skipped=%d time=%.2fs%n",
                summary.getTestsStartedCount() + summary.getTestsSkippedCount(),
                summary.getTestsSucceededCount(),
                summary.getTestsFailedCount(),
                summary.getTestsSkippedCount(),
                (summary.getTimeFinished() - summary.getTimeStarted()) / 1000.0);

        if (summary.getTestsFailedCount() > 0) {
            out.println("FAILED");
            System.exit(1);
        }
        out.println("OK");
    }
}
