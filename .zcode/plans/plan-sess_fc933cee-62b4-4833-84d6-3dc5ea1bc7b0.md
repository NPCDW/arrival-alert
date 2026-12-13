## Context
手机操作产生的短暂加速度会被误认为地铁启动或制动。目前 `InertialRideEstimator` 的启动门槛为 1.2 秒、制动门槛为 1.1 秒。此次统一改为：**同方向、满足现有幅度要求的有效信号连续至少 5 秒，才确认地铁加速或减速；不足 5 秒的候选作为干扰丢弃。**

## 实施方案
1. **调整识别门槛** — `app/src/main/java/com/arrivalalert/core/InertialRideEstimator.java`
   - 将启动与制动的持续时间统一为 `5_000 ms`，覆盖候车时识别启动、已知行驶方向时识别制动，以及手动确认匀速后的制动识别。
   - 复用 `observeAxisCandidate()`、`observeSegment()` 和 `breakContinuity()`，不累计多次短暂脉冲。信号低于阈值、方向不符或采样间隔超过现有连续性限制时，重新计时；无效数值采样也清除连续性证据。
   - 不足 5 秒不得进入 `STARTING` / `BRAKING`，不得触发减速提醒或增加站数。保留现有滤波、制动冲量、停稳确认、明显姿态变化与传感器中断保护。
   - 继续使用 `RideService.onSensorChanged()` 已提供的传感器单调时间戳，不依赖系统时钟或定时器补足 5 秒。
2. **更新并补充测试**
   - `app/src/test/java/com/arrivalalert/core/InertialRideEstimatorTest.java`：调整旧的短时有效轨迹；覆盖不足 5 秒不确认、恰好达到 5 秒确认、有效长轨迹正常计站，以及静止、方向变化、采样缺口和无效数值打断计时。验证重复短脉冲不会累计，正反向行程和手动确认匀速仍正常。
   - `app/src/test/java/com/arrivalalert/ArrivalAlertsTest.java`：把原先 1.8 秒制动即可提醒的用例改为有效长制动，并增加短制动不震动、不报站的回归测试；保留提醒去重和震动采样屏蔽验证。
3. **同步说明** — `README.md`
   - 说明加速、减速需连续达到 5 秒；短暂手机操作不作为地铁启停，减速提醒会在达到门槛后触发。保留加速度计能力边界与校准说明。

## 验证与交付
- 使用现有 JDK / Android SDK 运行 `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`。
- 用合成传感器轨迹验证完整链路：短加减速不改状态、不提醒、不计站；有效启动 → 匀速 → 连续 5 秒制动 → 停稳正常计站，目标站提醒仍只触发一次。
- 构建和测试通过后，按 `AGENTS.md` 检查 `CNB_VSCODE_PROXY_URI`，交付仅提供本次 APK 的已验证下载地址；变量未设置时提供 APK 本地路径。
- 若没有可连接的 Android 测试设备，明确说明未进行真机验证。