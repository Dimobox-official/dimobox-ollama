# Установка TripoSR для плагина photo3d. Запустить один раз: powershell -File setup.ps1
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path "TripoSR")) {
    git clone --depth 1 https://github.com/VAST-AI-Research/TripoSR.git
}

python -m pip install --upgrade pip
# CUDA-версия torch; если нет NVIDIA — замените на: python -m pip install torch
python -m pip install torch torchvision --index-url https://download.pytorch.org/whl/cu121
python -m pip install -r TripoSR\requirements.txt
python -m pip install trimesh flask 2>$null

Write-Host ""
Write-Host "Готово. Запуск сервера: python server.py"
Write-Host "Плагин photo3d.json положите в папку плагинов Dimobox и включите в Настройки -> Плагины."
