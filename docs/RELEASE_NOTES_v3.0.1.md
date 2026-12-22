# DoneList v3.0.1 发布说明

2026-12-22 · Android 10 及以上 · versionCode 6

## 安装与升级

使用 `releases/v3.0.1/DoneList-v3.0.1-release.apk`。已安装 `v1.0.0` ～ `v3.0.0` 正式版的用户可直接覆盖安装并无损保留全部本地数据（建议升级前在「设置与数据」导出一份 JSON 备份）。Debug 包使用独立包名（`com.donelist.app.debug`）与数据目录。

## 本次变化

- **成长页「累计投入」卡片精简**：移除原「时间的刻度」3 选 1 换算器（不再把真实专注小时生硬折算为「课程 / 阅读 / 耐力训练」），改为直接展示真实累计专注时长（如 `18 小时 25 分钟`），并保留完成件数、复盘次数与各标签投入分钟分布。
- **GitHub 开源发布准备**：
  - 新增根目录 `README.md`，补充完整功能与上手用法说明、AI 伴生周蓝图工作流、自动匹配技巧、隐私与源码构建指引；
  - 新增 MIT 开源协议 `LICENSE`；
  - 新增 `.github/workflows/ci.yml` 单元测试工作流，并优化 `scripts/build.ps1` 使其优先读取环境变量与 `local.properties`（去除对单一本机 SDK 路径的强依赖）。

> 完整 v3.0 大版本升级内容（行动力 v3 能量主轴、4 段每日总结模板、挂靠筛选、多任务一键切换与整数秒滑块、蓝图极简瘦身、120Hz 高刷与 R8 瘦身）详见 [RELEASE_NOTES_v3.0.0.md](RELEASE_NOTES_v3.0.0.md)。

## 验证范围

主分支全量回归中，Debug 和 Release 各通过 **187 项测试**（合计 **374 次执行**，0 失败 / 0 错误 / 0 跳过），完成 R8 优化 Release 构建、ZIP 全量 CRC 校验与 APK Signature Scheme v2 验签。

## 文件校验

| 文件 | 字节数 | 大小 | SHA-256 |
| --- | ---: | ---: | --- |
| `DoneList-v3.0.1-release.apk` | 4,945,598 | 4.72 MiB | `BC8CCFB4770604DFD9707A15E4F420FE1B00581700162D197B08CDB8EB42E862` |
| `DoneList-v3.0.1-debug.apk` | 64,612,969 | 61.62 MiB | `30BA01CBD68F15D03DDE1D930E0751B97ED6D24A423222CFF2A9EC9CB32AF503` |

正式包名为 `com.donelist.app`，已通过 APK Signature Scheme v2 验签，签名证书与 `v1.0.0` ～ `v3.0.0` 完全一致。

证书 SHA-256 为 `A2CA684DDF7B0203D8DF1057C7CFD03E94CFABD7821604BA5F3FE693485B94B2`。
