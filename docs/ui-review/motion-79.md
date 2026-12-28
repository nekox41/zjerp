# ERP Next #79：动效与加载实测

## 设计改动（目标，不是耗时承诺）

- `--erp-motion-fast/menu/enter/exit` 分别 100/160/200/140ms；状态、焦点、错误提示与筛选无需等待动效。取消整页入场、过度位移、重型背景模糊。弹窗保留局部来源（±8px）；抽屉/底部表单仅 12px，主体以透明度/transform 入退场，实际 animationend 完成退出；减少动态模式立即关闭。主题仅保留克制开关弹性，日历 160ms，步骤切换 160ms。
- 工作台/合同项目主路径仍同步加载；技术服务交付、中间人维护、设备、模板、账号、迁移、系统状态、PDF 分色按原路由分支动态加载。首次进模块立即显示状态，失败显式提示重新加载页面；离开 pending route 不保留实例，不展示旧数据。错误恢复重载会重新验证会话，无自动重试业务请求。
- 移除 Google Fonts 网络引用，选择本机可用的 DM Sans / Noto Sans SC / Microsoft YaHei UI / Microsoft YaHei / PingFang SC / Hiragino Sans GB / Noto Sans CJK SC / system-ui。没有引入字体文件或额外依赖；未实测用户设备字体下载延迟。
- 保持主题角色、业务数据、授权及原 permission shield、草稿/编号生命周期、#90 工作台规则不变。

## 合成正式构建 A/B

基线 `073c1ef7bedc84808245cf36cf2c3bde9a691c7c`（#76/#77/#78 均合并）、候选源码 `ee873e4c5955996274ed3874b2e93b73a0e4512c`（之后的提交仅补测试与记录）。同一云环境 Node 24.24.0 / Vite 5.3.2 / Chromium 158.0.8127.0；项目声明 Node 22，CI 另外验证。两次 `npm run build:prod` 成功。两份产物均由脚本自建 loopback HTTP、CSP 禁止第三方网络、无 gzip/Brotli 代理。接口仅合成固定空列表/假编号预留，非真实生产和设备性能。

|指标|基线|候选|
|---|---:|---:|
|入口 next JS (Vite kB)|585.27|342.04|
|入口 JS gzip (Vite kB)|191.71|112.51|
|入口 CSS (Vite kB)|210.38|145.01|
|概览冷访问 JS+CSS decoded bytes（4 assets）|947,155|617,981|
|概览冷访问 JS+CSS transfer bytes（含 HTTP 头）|948,355|619,181|
|概览热访问 JS+CSS transfer bytes|0|0|
|热访问浏览器缓存命中|4|4|

冷概览实际下载字节减少约 34.75%，入口 JS 减少约 41.56%。这不是全功能总包大小减少：在实际打开相应模块时另行加载 JS/CSS；8 个独立路由 JS 构建产物约 7.18–90.83 kB（未计共享与 CSS）。两端 CSP 都已阻止外部字体，不可把本次差异归因于真实字体网络耗时。

每组 3 次打开/取消合成合同，click→可见为点击捕获至首次 rAF 发现 panel opacity >0.1 的毫秒数，不是 INP 或最终内容完成；rAF p95 是固定 620ms 采样窗口里的帧间隔（含空闲），不是 FPS/动画帧率。CPU 4x 采用 CDP throttle，而非实体低端机。单次序列受云调度与浏览器影响；长任务是 performance observer 统计，未设性能硬门槛。

|宽度|CPU|动效|click→可见三样本 ms 前→后|rAF p95 ms 前→后|冷 longtask 数 前→后|热 longtask 数 前→后|交互 longtask 数 前→后|
|---|---|---|---|---|---|---|---|
|1280|1x|正常|101/43/44 → 23/28/27|66.7→16.7|2→0|0→0|0→0|
|1280|1x|减少|159/76/95 → 26/27/28|50.1→16.8|1→0|0→0|0→0|
|1280|4x|正常|222/128/116 → 46/39/47|83.3→16.8|3→3|0→0|1→2|
|1280|4x|减少|274/144/185 → 29/21/39|66.6→16.8|2→2|1→0|2→1|
|390|1x|正常|59/33/46 → 24/27/29|33.3→16.7|1→1|0→0|0→0|
|390|1x|减少|77/46/45 → 28/27/27|16.8→16.7|0→0|0→0|0→0|
|390|4x|正常|213/102/104 → 103/47/39|33.4→33.3|2→3|0→1|2→1|
|390|4x|减少|209/120/127 → 42/35/32|16.8→16.73|2→4|0→2|2→4|

各组可见反馈样本变短；正常 desktop 420ms / mobile 260ms CSS 入场变为 200ms，减少动态实际 0s；模糊由 blur(5px) 变为 none（基线 reduced 同样有 blur）。4x 下交互和冷/热长任务混合变化，仍有 146–160ms 长任务，不能宣称全面改善、60fps 保证或生产 SLA。后续应在真实终端、使用真实数据形态和网络环境测量。

复现：分别 checkout 基线/候选并构建前端，在候选 `frontend` 目录使用提供 Playwright 和 Chromium 的隔离测试环境运行：

```sh
DIST_DIR=/path/to/baseline/frontend/dist CHROMIUM_PATH=/path/to/chromium node tests/motion-profile.cjs > before.json
CHROMIUM_PATH=/path/to/chromium node tests/motion-profile.cjs > after.json
CHROMIUM_PATH=/path/to/chromium node tests/lazy-route-motion-browser.cjs
```

`motion-profile.cjs` 使用冷新 context、热 reload、每组相同 API；检查无未释放合成编号。`lazy-route-motion-browser.cjs` 验证桌面/移动正常及减少动态，延迟导入、未完成导航取消、复访只触发一次业务请求、禁止外部字体请求、失败 reload 恢复、越权深链不读取数据、实际 native modal 的 200ms/0s、无 blur、关闭中切换减少动态、Esc 与焦点回归、主题切换。
