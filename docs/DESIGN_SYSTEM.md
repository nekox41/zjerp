# 众基 ERP Next · 视觉基础

适用于 `/next.html`，不覆盖旧 ERP。目标是让档案、工作台、设备与交付延续同一套蓝白品牌，而不是让所有信息看起来同样重要。页面应先表达当前业务和下一步，再表达装饰。

## 主题角色

唯一的双主题定义在 `frontend/src/next/theme/tokens.css`。手动切换和首次跟随系统使用既有 ThemeSwitch / `erp-next-theme` 机制。不要在组件内复制一份深色主题。旧 `--erp-fg-色号`、`--erp-bg-色号`、`--erp-border-色号` 均为兼容映射；新组件按含义选下表中的变量。

| 用途 / CSS 变量（统一前缀 `--erp-`） | 浅色 | 深色 |
|---|---|---|
| canvas / surface：页面底 / 信息面板 | #f3f5f8 / #ffffff | #101824 / #182233 |
| text / muted：业务正文 / 次要说明 | #1c2c43 / #50627b | #e4edf8 / #acbdd1 |
| accent / accent-soft：交互、选中，而非状态 | #254fbd / #ecf1ff | #a6bfff / #263657 |
| on-accent：填充主按钮前景 | #ffffff | #15243a |
| border / divider：装饰框 / 行分隔 | #dde4ec / #e8edf2 | #334357 / #293748 |
| control-border：需要定位的控件边界 | #728299 | #7389a2 |
| warning / warning-soft：待确认、需关注 | #97510f / #fff0de | #f6be8d / #402e23 |
| success / success-soft：已完成、保存成功 | #176a48 / #e8f6ee | #98d6ac / #203d35 |
| danger / danger-soft：错误、破坏性操作 | #b52d32 / #fdeded | #ffadb0 / #42282e |

状态保留文字（如“待邮寄”“已完成”“无法加载”），不能只换颜色。数字未知不显示成零。装饰分隔线不承担控件辨识；焦点和操作边界单独验收，不靠浅灰边框。

## 尺度与组件

- 页面标题 25px，分区 18px，正文 14px，辅助 12px；字号使用 rem 尊重系统默认字号。金额右对齐、使用等宽数字。间距 4 / 8 / 12 / 16 / 24 / 32px。
- 默认控件最小高度 38px，手机 44px，桌面行操作至少 32px；行默认 50px，高内容可撑开。控件圆角 8px，卡片 12px，桌面弹窗 16px，手机保留底部抽屉结构。
- 同一操作区保留一个主要动作，危险动作与常用动作分开。输入框需要可见标签或可读名称。空态、失败和加载是三种不同状态，失败要有重试入口。
- 共享图标 `theme/ErpIcon.vue`：20px、1.8 线宽、currentColor，只作装饰；图标按钮必须有可读名称。使用真实 button 的 disabled、aria-busy 和 focus-visible；不要为方便删除键盘焦点。
- 减少动态效果和主题开关持久化逻辑不变。本基座不规定业务页面过渡时序。

示例（已有 `primary-button` / `secondary-button` 也保留）：

```html
<label>项目名称 <input class="erp-field" name="projectName" /></label>
<button class="erp-button erp-button--primary">新建项目</button>
<button class="erp-button">取消</button>
<button class="erp-button erp-button--danger">删除档案</button>
<span class="erp-badge erp-badge--warning">待确认</span>
```

## 交接与回归

- 档案、首页以及项目页面复用 `.erp-page-title` / `.erp-section-title` / `.erp-meta`、`.erp-card`、`.erp-table` 和 `.erp-money`；需要新布局就组合它们，不把组件颜色拷贝回业务页。
- 保持表格局部横滚、长中文名称可查看、手机控制不越界；弹窗 teleport 到 body，在同一个主题根下消费 token。焦点不以鼠标 hover 代替。
- 对齐主题基座与后续信息架构改动：基座只定义颜色、比例、通用状态；档案/工作台/项目任务负责实际入口、字段主次和布局；动效任务负责节奏/交互可中断性。模板或业务职责改动不应重新定义整套主题。
- `frontend/tests/next-theme-browser.cjs` 用真实构建产物 + 虚构 API 数据验证两主题、六个宽度（1440/1280/1024/768/390/320）、表格及详情、焦点/禁用、长名称、系统跟随与持久化，并通过真实服务工作包的照片导入控件验证原生文件选择器键盘激活、焦点和前景色。运行方式：
  `cd frontend && npm run build:prod && CHROMIUM_PATH=/path/to/chromium node tests/next-theme-browser.cjs`（环境需有 Playwright）。可用 `THEME_SCREENSHOTS=/tmp/visuals` 保存截图。
- 普通文字实际颜色对比 ≥4.5:1，关键操作边界/焦点 ≥3:1。用页面 computed style 计算，不只测静态色板；具体页面使用自定义背景、透明遮罩时仍需复核。

### 真实入口样例（虚构数据）

[浅色桌面：合同表格、金额和键盘焦点](assets/theme/contract-light.webp) · [深色手机：合同详情、待确认状态](assets/theme/contract-dark-mobile.webp)

此次基线六个视口均无整页横向溢出。实测浅/深两组，侧栏说明 6.22/8.33，统计说明 5.70/9.30，选中服务类别 6.34/6.59，表头 5.59/7.25；输入框边界 3.91/4.43。测量基于此 fixture 的 computed style，包括实际元素及其祖先背景色；不代表第三方内容或所有页面都已审计。

暗色实心操作不能固定白色前景，使用 accent/on-accent 配对。上传标签保留原生 input（视觉隐藏但不禁用键盘聚焦），`focus-within` 显示标签焦点，disabled 对应实际 input。照片导入真实入口实测浅/深文字对比 7.16/8.56，桌面和手机均以键盘打开文件选择并在虚构接口上传；手机主题开关最小高度 44px。

## 档案页面（#76）
四类档案使用 `directory/DirectoryShell.vue` 的真实总数、统一搜索、新建、筛选与次要操作插槽；目录保持独立权限/业务查询。详情使用 `DirectoryDetail.vue` 包装原有原生 ModalDialog，保留关闭与焦点恢复，不改表单或路由状态逻辑。宽屏从右侧展开并标记列表选中行，窄桌面用宽详情窗，手机用全高详情；768–1024px 提供导航收放，较窄平板使用卡片。合同手机列表优先名称、甲方、金额，保留编号复制、全部服务类型、中间人、附件等摘要；低频工具收在“更多”，不取消原权限或功能。

实际入口 + 虚构数据截图（依次员工、中间人、甲方、合同）：
- [桌面浅色列表](assets/archive/desktop-light.webp)
- [桌面深色详情](assets/archive/desktop-dark-details.webp)
- [手机浅色列表](assets/archive/mobile-light.webp)
- [手机深色详情](assets/archive/mobile-dark-details.webp)

运行 `CHROMIUM_PATH=/path/to/chromium node frontend/tests/archive-layout-browser.cjs` （先构建前端；可设置 ARCHIVE_SCREENSHOTS）。六种宽度、两种主题、四类真实入口通过验证，手机390px两条合同名称在首屏可见；320px使用只读账号验证不显示新建/修改/合并操作。为保证业务行为，继续运行现有分页、表单草稿、远程选择器、中间人合并、综合服务项目及路由权限回归。
