# Web / Desktop UI 维护指南

Web 和 Electron 共用 `ui/packages/features`。组成入口 `src/index.tsx` 只负责页面路由、工作区会话、连接状态、全局更新和应用外壳挂载；各页面分别在 `*-page.tsx`，原生窗口/命令面板在 `app-shell.tsx`，导航类型和入口配置在 `navigation.ts`，受限的 Desktop IPC 类型在 `desktop-bridge.ts`，后端启停入口在 `local-service-setup.tsx`，共同展示组件和格式化函数在 `feature-shared.tsx`。新增功能时优先维护相关页面或独立组件，不从功能模块反向引入组成入口。

- 保留 Desktop 本地权限边界：Web 不获得本机服务管理权限，便携与系统后端启停独立；启停时禁用重复操作。
- 运行中心保持 API 原始执行状态，并单独展示渠道受理、送达验证状态与可用的回执编号。旧 Service 的 SUCCEEDED 不能被解释成最终送达；Dry Run 也不表示真实发送。
- 页面通过 API Client 访问后端；所有真实发起发送均经过确认，UI/组件测试仅模拟 API 或使用隔离 Dry Run。
- `cd next/ui && pnpm check && pnpm --filter @wepush-next/web e2e` 完成类型检查、单测、生产构建和浏览器回归。测试应覆盖取消操作、失败状态、权限限制以及兼容旧服务的路径。
- 发布元数据检查会调用 `node next/scripts/verify-ui-boundaries.mjs`，限制组成入口和各独立模块大小且禁止反向依赖入口。模块超过当前预算时按职责拆分；不要通过删除业务功能或压缩格式来绕过门禁。
- 原生桌面真实回归必须使用一次性用户目录、独占端口和合成测试数据。发现用户服务占用测试端口时停止本机真实回归，等待隔离 CI，不停用户服务。
