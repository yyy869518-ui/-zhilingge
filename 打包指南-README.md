# 智灵阁 · 安卓套壳工程与打包指南（v1.3.1）

这是把 `agent-chat.html` 套成安卓 APK 的 Capacitor 工程。按下面步骤，有了新的网页代码就能自己重新生成安装包。

## 一、目录里都有什么

```
app-shell/
├── www/index.html          # 应用网页源码（打包时被拷进 APK）
├── capacitor.config.json   # 应用名、包名、web 目录等配置
├── package.json            # Node 依赖声明
├── keystore/
│   └── zhiling.keystore    # 固定签名文件（重要，别丢）
└── android/                # 安卓原生工程（Capacitor 生成）
    ├── app/build.gradle     # 版本号、签名配置都在这里
    └── ...
```

## 二、打包前需要的环境（一次性装好）

1. **JDK 21**（必须 21，低版本编译不过）。
2. **Android SDK**：platform-tools、android-36、build-tools 36.0.0；路径写在 `android/local.properties` 的 `sdk.dir` 里，换电脑要改成你本机的 SDK 路径。
3. **Node.js**（自带 npm）。
4. 工程目录下先装一次依赖（只有第一次或换机器时需要）：

```bash
npm install
```

## 三、有了新 HTML 后，重新出包（日常流程）

假设你改好的网页文件叫 `agent-chat.html`：

### 1. 把网页放进工程
把新网页复制覆盖到 `www/index.html`：

```bash
cp agent-chat.html www/index.html
```

### 2. 把网页同步进安卓工程

```bash
npx cap copy android
```

### 3. （可选）改版本号
打开 `android/app/build.gradle`，找到：

```gradle
versionCode 6
versionName "1.3.1"
```

- `versionName`：给人看的版本号，如 `1.3.2`；
- `versionCode`：整数，**每次出包必须往上加 1**（6 → 7 → 8…），否则手机会提示"相同版本"无法覆盖安装。

### 4. 编译出正式 Release 包（固定签名）

```bash
cd android
# Linux/Mac 先指定 JDK21，并清空代理变量：
unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy ALL_PROXY all_proxy PROXY
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64

./gradlew assembleRelease --no-daemon
```

编译成功后，APK 在：

```
android/app/build/outputs/apk/release/app-release.apk
```

把这个文件发到手机安装即可。如需临时调试包，也可执行 `./gradlew assembleDebug`，同样使用本固定签名。

## 四、签名信息（固定，别泄露）

为了以后能**覆盖安装**，所有包都用下面这同一个签名文件签名：

| 项 | 值 |
| --- | --- |
| 签名文件 | `keystore/zhiling.keystore` |
| 别名 alias | `zhiling` |
| 仓库密码 storepass | `zhiling2026` |
| 密钥密码 keypass | `zhiling2026` |
| 有效期 | 100 年 |

- 这个 keystore 一定要随工程一起永久备份；丢了就没法再给旧包做覆盖升级，只能卸载重装。
- 密码已写在 `android/app/build.gradle` 的 `signingConfigs.zhiling` 里。

> 注意：你手机上最初几版是用安卓临时 debug 签名装的。从这套固定 keystore 出的第一个包算起签名才统一；如果首次切换时手机提示签名不一致，卸载那一次即可，之后的新版本都能正常覆盖安装。

## 五、应用标识

- 包名 applicationId：`com.self.agentchat`
- 应用名：智灵阁（在 `capacitor.config.json` 和安卓 `strings.xml` 里）

## 六、常见问题

- **报 JAVA_HOME 无效 / 版本不对**：确认用的是 JDK 21，且 `JAVA_HOME` 指向 21 目录。
- **SDK 找不到 / MalformedURLException**：清掉代理变量再编译；检查 `local.properties` 的 `sdk.dir` 是否正确。
- **手机提示"相同版本"**：把 `versionCode` 加 1、`versionName` 也更新，重新打包。
- **装上后网页还是旧的**：确认第 2 步 `npx cap copy android` 执行过，且 `www/index.html` 已是新代码。
- **想压出正式包**：默认就是 `assembleRelease`，用 zhiling.keystore 正式签名；Debug 仅用于临时调试。
