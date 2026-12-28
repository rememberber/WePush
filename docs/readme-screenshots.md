# 产品文档截图来源

这些截图用于介绍真实界面，而非证明真实渠道投递成功。截图没有使用已安装软件的用户目录、实际收件人、账号凭据或者个人桌面画面。

| 版本 | 来源 | 验证边界 |
| --- | --- | --- |
| Classic 5.4.1 | 正式源码提交 `3db10b23f88ae549473ac50913271f8bfcb555d7`（`v5.4.1`），macOS Apple Silicon，Swing 原生 UI | 在独立工作树中编译，使用 `scripts/run_classic_ui_smoke.py` 的两种主题和临时 profile，截取应用组件。7 个标签和独立工作台通过，2/2 空跑、本地 HTTP 实际请求为 0。演练期间主动关闭自动更新并限制外部联网，不展示真实默认设置截图。 |
| Next 1.8.0 | 正式源码提交 `49087a6f33f3365fd05efda169221e0c829e687a`（`next-v1.8.0`）， Chromium WebUI | 独立工作树以原锁文件构建。127.0.0.1 本地静态站点，Playwright 隔离浏览器、合成 Service API 响应，禁止所有写入和外部请求。展示的是共享 Web 界面及模拟数据（示例中只列 3 个 Provider），不冒充真实远端 Service 或 Tauri 专属系统界面。 |
| Classic 旧版 | 2023 年仓库原有截图 | [历史截图](classic-screenshot-history.md)原样保存，不能作为最新版 UI 说明。 |

## 复现 Classic

在独立 checkout、Java 25 和桌面环境中：

```bash
mvn -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target/classic-test-classpath.txt
python3 scripts/run_classic_ui_smoke.py
```

查看生成的 `target/classic-ui-check/{dark,light}/`。仅选择合成截图；设置截图中的自动更新选项在测试中显式关闭，不能用于说明安装默认值。

## 复现 Next

在独立 checkout 中执行 `cd next/ui && pnpm install --frozen-lockfile && pnpm --filter @wepush-next/web build`。使用 Playwright 的 `apps/web/e2e/p2-overview-api.spec.ts` 和 `run-monitor-reliability.spec.ts` 等现有合成 API fixture，在本机临时浏览器中捕获总览、六步向导、三分钟安全演练和 Dry Run 明细。禁止真实供应商访问和业务写入。正式发行验收记录见 [Next 1.8.0](../next/docs/releases/1.8.0.md)。
