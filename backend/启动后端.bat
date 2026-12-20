@echo off
chcp 65001 >nul
title 棋子大杂烩 - 后端推理服务
cd /d "%~dp0"
echo 正在启动棋子大杂烩后端推理服务...
echo 保持这个窗口开着，手机才能走后端推理。
echo.
py -3 server.py --host 0.0.0.0 --port 8765
if errorlevel 1 (
  echo.
  echo 启动失败：请确认已安装 Python 3。
)
pause