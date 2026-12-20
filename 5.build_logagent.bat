@echo off
set CONTAINER=logagent
set TAG_A=%DATE:~8,2%.%DATE:~3,2%.%DATE:~0,2%
set TAG_A=%TAG_A: =0%
set TAG_B=%TIME:~0,2%%TIME:~3,2%
set TAG_B=%TAG_B: =0%
set TAG=%TAG_A%%TAG_B%

docker build -t 192.168.60.24:5000/%CONTAINER%:latest docker-agent
docker tag 192.168.60.24:5000/%CONTAINER%:latest 192.168.60.24:5000/%CONTAINER%:%TAG%
docker push 192.168.60.24:5000/%CONTAINER%:latest
docker push 192.168.60.24:5000/%CONTAINER%:%TAG%

echo %CONTAINER%:%TAG%

