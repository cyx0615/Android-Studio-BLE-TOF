# Android-Studio-BLE-TOF
两轮平衡车安卓端上位机软件，基于Kotlin + Android BLE，搭配STM32平衡车主控使用。

## ✨ 项目功能
1. HC-04 BLE蓝牙连接下位机
2. 虚拟摇杆：LV、RH 摇杆数据发送
3. TOF测距接收、距离显示
4. 距离阈值报警提示

## 📌 通信协议
- 通信方式：BLE蓝牙
- 下发：摇杆控制数据
- 上报：TOF距离数据

## 📱 开发环境
- Android Studio
- 语言：Kotlin
- 最低适配：Android 10+
- 下位机：STM32平衡车主控

## 📂 仓库说明
- `app/src/main/java`：业务逻辑、蓝牙、摇杆代码
- `app/src/main/res/layout`：UI布局文件
- 存在编译错误，为v1.0基础版本，持续迭代修复

## 📜 版本记录
- v1.0：基础版本，BLE连接、摇杆发送、TOF数据接收框架完成
