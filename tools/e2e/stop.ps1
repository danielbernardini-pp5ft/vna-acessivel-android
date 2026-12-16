Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -like '*adb_e2e.py*' } | ForEach-Object {
    Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
}
