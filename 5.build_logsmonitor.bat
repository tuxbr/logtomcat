@echo off
rem Publica as novidades mostradas apos o login, a partir dos commits (veja o README)
node "%~dp0scripts\novidades.mjs" --publicar
if errorlevel 1 exit /b 1
rem Incrementa a versao exibida no painel, se houver codigo novo
node "%~dp0scripts\versao.mjs"
if errorlevel 1 exit /b 1

set CONTAINER=logsmonitor
set TAG_A=%DATE:~8,2%.%DATE:~3,2%.%DATE:~0,2%
set TAG_A=%TAG_A: =0%
set TAG_B=%TIME:~0,2%%TIME:~3,2%
set TAG_B=%TAG_B: =0%
set TAG=%TAG_A%%TAG_B%

docker build -t 192.168.60.24:5000/%CONTAINER%:latest .
docker tag 192.168.60.24:5000/%CONTAINER%:latest 192.168.60.24:5000/%CONTAINER%:%TAG%
docker push 192.168.60.24:5000/%CONTAINER%:latest
docker push 192.168.60.24:5000/%CONTAINER%:%TAG%

echo %CONTAINER%:%TAG%

