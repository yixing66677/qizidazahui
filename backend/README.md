# 棋子大杂烩 · 本机后端推理服务

在 Windows 电脑上运行原生 AI 引擎，给 App 提供远程算棋接口。

## 启动

双击 `启动后端.bat`，或者在命令行执行：

```
py -3 backend\server.py --host 0.0.0.0 --port 8765
```

启动后窗口会打印本机局域网地址，例如：

```
App 可填写的后端地址： http://192.168.1.23:8765
```

## App 设置

1. 手机和电脑连接同一个 Wi-Fi。
2. 打开 App 主界面，点击右上角「接入后端」。
3. 填入打印出来的地址（如 `http://192.168.1.23:8765`），点击「测试连接」，显示成功后保存。
4. 之后所有原生引擎棋种（中国象棋、国际象棋、将棋、围棋、五子棋/连珠、黑白棋、Fairy 变体、Scan 跳棋、四子棋、六子棋）都会改走电脑后端，不再启动手机本地引擎。
5. 清空地址并保存即可恢复本地 AI。

## 接口

- `GET /api/health`：健康检查，返回各引擎是否就位。
- `POST /api/move`：让指定引擎算一手。
- `POST /api/state`：Fairy-Stockfish 局面解析（FEN + 合法着法）。

## 注意事项

- 首次启动 KataGo 算第一手围棋需要加载模型，可能要等十几秒；之后会常驻复用。
- 如果手机连不上，请检查 Windows 防火墙是否放行 Python / 8765 端口，并确认手机与电脑在同一局域网。
- 后端只负责原生引擎类棋种；双陆棋、马来西亚象棋、8×8 跳棋、其他棋种和斗地主/麻将等内置小游戏继续在手机本地运行。
- 后端需要 Windows 上的 Python 3 环境；首次使用请按 `server.py` 中的引擎路径配置各引擎可执行文件。

## 仓库与大型文件说明

主 Git 仓库仅保留后端 Python 源码、启动脚本和说明文档；以下内容体积较大或包含独立第三方仓库 / 版权文件，**未提交到主仓库**：

| 目录 / 文件 | 内容 | 说明 |
| --- | --- | --- |
| `backend/engines/` | 各引擎可执行文件与评估数据（Stockfish、YaneuraOu、KataGo、Fairy-Stockfish、Edax、Rapfi、Pikafish 等） | 需在本机准备 |
| `backend/models/` | 麻将 / 斗地主等模型权重（如 Mortal、国标麻将模型） | 需在本机准备 |
| `backend/downloads/` | 引擎与模型下载压缩包缓存 | 可删除 / 重新下载 |
| `backend/third_party/` | douzero、Mortal、PyMahjongGB 等第三方源码及编译产物 | 请从各自上游仓库获取 |
| `backend/src/fairy_new/` | Fairy-Stockfish 源码副本及编译产物 | 请从上游获取 |
| `backend/src/connect4/` | PascalPons/connect4 四子棋求解器源码副本 | 请从上游 https://github.com/PascalPons/connect4 获取 |
| `backend/*.dll`、`*.pyd`、`*.exe` | Windows 运行库与编译好的扩展 | 需自行准备 |

只启动 `server.py` 的 `/api/health` 做连通性测试时，缺少部分引擎不会影响服务启动，页面会显示对应引擎未就绪。