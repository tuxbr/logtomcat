@echo off
rem Publica as novidades mostradas apos o login, a partir dos commits (veja o README)
node "%~dp0scripts\novidades.mjs" --publicar
if errorlevel 1 exit /b 1
rem Incrementa a versao exibida no painel, se houver codigo novo
node "%~dp0scripts\versao.mjs"
if errorlevel 1 exit /b 1

set TAG_A=%DATE:~8,2%.%DATE:~3,2%.%DATE:~0,2%
set TAG_A=%TAG_A: =0%
set TAG_B=%TIME:~0,2%%TIME:~3,2%
set TAG_B=%TAG_B: =0%
set TAG=%TAG_A%%TAG_B%
set APP=826718269742.dkr.ecr.us-east-1.amazonaws.com/logsmonitor


aws ecr get-login-password --region us-east-1 | docker login --username AWS --password-stdin 826718269742.dkr.ecr.us-east-1.amazonaws.com

docker build -t %APP%:latest .
docker tag %APP%:latest %APP%:%TAG%
docker push %APP%:latest
docker push %APP%:%TAG%

echo %APP%:%TAG%


