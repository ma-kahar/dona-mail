# Tests, then builds dist\DonaMail and the installer dist\DonaMail-Setup-<version>.exe
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

python -m unittest discover -s tests
if ($LASTEXITCODE) { throw 'The tests failed.' }

python -m PyInstaller --noconfirm --clean --onedir --windowed --name DonaMail --icon "$PSScriptRoot\assets\dona.ico" `
    --add-data "$PSScriptRoot\donamail\ui;donamail/ui" --add-data "$PSScriptRoot\assets\dona.ico;assets" `
    --collect-data tzdata --distpath dist --workpath build --specpath build run.py
if ($LASTEXITCODE) { throw 'PyInstaller failed.' }

$version = python -c "from donamail.main import VERSION; print(VERSION)"
$iscc = @("$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe", "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
    "$env:ProgramFiles\Inno Setup 6\ISCC.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { throw 'Inno Setup 6 is not installed: winget install JRSoftware.InnoSetup' }
& $iscc "/DAppVersion=$version" installer\DonaMail.iss
if ($LASTEXITCODE) { throw 'Inno Setup failed.' }
