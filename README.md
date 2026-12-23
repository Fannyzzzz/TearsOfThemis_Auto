# ThemisAuto

基于 Android 原生 Kotlin、本地离线中文 OCR（ML Kit）与无障碍 / Shizuku 模拟点击实现的移动端 UI 自动化学习项目。

> **项目状态：积极开发与调试中（WIP）**
> 本项目目前仍处于早期开发和真机调试阶段，部分任务流程、不同屏幕比例（如 16:9 / 20:9）及机型适配仍在持续完善中，可能会出现识别偏差或需要微调的情况，使用前请留意运行状态。

> **免责声明与使用须知**
> 1. 本项目仅用于个人 Android 自动化测试、离线 OCR 与状态机架构的技术学习与代码备份，**无面向公众分发或提供服务之意图**。
> 2. 本项目仅通过系统标准截屏与模拟点击接口运行，**不涉及任何内存修改、反编译、封包拦截或客户端篡改**。
> 3. **严禁**将本项目用于任何商业盈利、代练、批量挂机等违规行为。使用第三方自动化脚本可能存在违反目标应用用户协议的风险，一切后果由使用者自行承担。
> 4. 请勿在任何官方社区、评论区或公域平台提及或宣传本项目。

---

## 核心特性

- **100% 本地离线运行**：内置端侧中文文字识别模型，无需联网、无需 API Key、不采集或上传任何用户数据。
- **双输入通道自动适配**：
  - **Shizuku 模式**：适用于对后台无障碍服务管控严格的国产 ROM（如 OriginOS / HyperOS），稳定防掉线。
  - **无障碍服务模式**：免 Root、免电脑、免 Shizuku，开箱即用。
- **内置安全兜底机制**：
  - 前台应用锁定：若中途切换出目标界面（来电/切应用/回桌面）立刻自动中止，防止误点；
  - 消费与体力保护：检测到体力不足、消耗代币或疲劳上限提示时强制取消；
  - 复盘次数严格校验：未读到与目标一致的次数时自动取消，绝不盲点确认；
  - 单任务超时与异常隔离：单步超时自动尝试恢复并返回主界面。
- **高度可配置**：支持在主界面自由勾选任务、自定义进修次数、自定义外勤各区次数与属性编组映射、自定义异常关卡目标道具与复盘次数。

---

## 目录结构

- `app/src/main/java/com/themisauto/app/service/`：无障碍服务与 `MediaProjection` 截屏服务
- `app/src/main/java/com/themisauto/app/shizuku/`：Shizuku AIDL 特权点击服务封装
- `app/src/main/java/com/themisauto/app/ocr/`：离线中文 OCR 封装与归一化 ROI 匹配
- `app/src/main/java/com/themisauto/app/engine/`：任务调度器、配置持久化与统一输入驱动
- `app/src/main/java/com/themisauto/app/tasks/`：模块化日常任务与通用弹窗兜底逻辑
- `app/src/main/java/com/themisauto/app/overlay/`：可拖动悬浮控制条与一键 OCR 调试

---

## 构建方式

### 1. 本地编译（需 JDK 17 与 Android SDK 35）
```bash
./gradlew assembleDebug
```
编译产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 2. GitHub Actions 云端编译
项目已内置 `.github/workflows/build-apk.yml`，推送至 `main` 分支或在 Actions 页面手动触发即可自动构建 Debug APK。
