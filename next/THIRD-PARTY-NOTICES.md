# Third-Party Notices

WePush Next 自身依据仓库根目录的 MIT License 发布，并使用多个开源依赖。各依赖仍分别受其原始许可证约束。

主要运行时组件包括：

| Component | License family |
| --- | --- |
| Spring Boot, gRPC Java, Jackson, AWS SDK for Java, PF4J | Apache License 2.0 |
| React, Electron（旧壳）, Vite | MIT License |
| Tauri 2 / Tauri plugins, Rust serde, Tokio, reqwest, keyring | MIT / Apache 2.0（依各组件具体许可） |
| WKWebView / WebView2 / WebKitGTK | 操作系统或用户安装的 WebView，依各供应方许可 |
| MCP TypeScript SDK, Zod, smol-toml | MIT License |
| PostgreSQL JDBC Driver | BSD 2-Clause License |
| Xerial SQLite JDBC | Apache License 2.0 |
| Bouncy Castle | MIT-style license |
| Eclipse Angus Mail / Jakarta Mail API | EPL 2.0 / GPL 2.0 with Classpath Exception |
| WinSW | MIT License |

上表用于方便识别主要组件，不代替各依赖分发内容中的版权和许可证文本，也不构成穷尽式法律审计。Windows 安装包内的 WinSW 固定为 2.12.0，并随附 `install/windows/WinSW-NOTICE.txt`。每个 GitHub Release 同时提供 CycloneDX JSON SBOM，记录该版本构建解析到的组件及版本；如表格、SBOM 与上游分发信息不一致，应以上游组件随附的许可证为准。
