# 更新记录

## 1.4
- 改名：ShelfMax → 速览卡片解锁（包名不变，覆盖升级不丢作用域）
- 新图标：双照片卡 + 加号徽章，含自适应图标（5 档 mipmap + anydpi-v26）
- 说明页重做：渐变头图、运行状态、三步指引、排查命令一键复制、打开 LSPosed / 关于
- 构建链支持资源：`aapt2 link --java` 生成 `R.java` 后再编译

## 1.3
- 增加版本自检日志（`target version` / `selfcheck`），速览升级导致目标缺失时会明确报警
- `ArrayList` 的构造 / `size` hook 改为懒加载，降低速览进程常驻开销

## 1.2
- 定位到真正的拦截点 `hr.c#c(int)`（`AddLauncherCardManager#getSingleCardNum`），
  在会被判超限时把计数改成 0
- 增加 `hr.c#a` / `hr.c#b` 返回码日志

## 1.1
- 反编译 `AssistantScreen.apk` 定位常驻卡片上限：`Nv.O#c` + `Nv.d.b`
- size 陷阱 + `sun.misc.Unsafe` 兜底重试；总数上限 120 → 999

## 1.0
- 初版：按资源名 / 方法名语义 hook（在混淆后的速览上匹配不到，已被 1.2 取代）
