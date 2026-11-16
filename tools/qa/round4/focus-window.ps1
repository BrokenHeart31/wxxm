# =============================================================================
# focus-window.ps1 —— 把标题匹配的浏览器窗口提到前台并最大化（录屏取景用）
#
# 为什么需要：EGO 的每个空间是**独立窗口**，脚本只能操作页面，无法决定哪个窗口在最上层；
# 桌面录屏(gdigrab)拍到的是最上层窗口，所以录之前必须先把目标窗口切到前台。
#
# 用法： powershell -File focus-window.ps1 -TitleFile D:\path\title.txt [-Maximize]
#       标题文件用 UTF-8 保存，避免 PowerShell 5.1 按 ANSI 读取中文脚本参数导致的乱码。
# =============================================================================
param(
  [Parameter(Mandatory = $true)][string]$TitleFile,
  [switch]$Maximize
)

$needle = [System.IO.File]::ReadAllText($TitleFile, [System.Text.Encoding]::UTF8).Trim()

Add-Type @"
using System;
using System.Runtime.InteropServices;
using System.Text;

public class Win32Focus {
  public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);
  [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);
  [DllImport("user32.dll")] public static extern int GetWindowTextLength(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool BringWindowToTop(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);
  [DllImport("user32.dll")] public static extern bool AttachThreadInput(uint idAttach, uint idAttachTo, bool fAttach);
  [DllImport("kernel32.dll")] public static extern uint GetCurrentThreadId();
}
"@

$found = New-Object System.Collections.ArrayList
$cb = [Win32Focus+EnumWindowsProc]{
  param($hWnd, $lParam)
  if ([Win32Focus]::IsWindowVisible($hWnd)) {
    $len = [Win32Focus]::GetWindowTextLength($hWnd)
    if ($len -gt 0) {
      $sb = New-Object System.Text.StringBuilder ($len + 1)
      [void][Win32Focus]::GetWindowText($hWnd, $sb, $sb.Capacity)
      $t = $sb.ToString()
      if ($t.Contains($needle)) { [void]$found.Add([pscustomobject]@{ Handle = $hWnd; Title = $t }) }
    }
  }
  return $true
}
[void][Win32Focus]::EnumWindows($cb, [IntPtr]::Zero)

if ($found.Count -eq 0) {
  Write-Output "[focus] NOT FOUND: $needle"
  exit 1
}

$target = $found[0]
$fg = [Win32Focus]::GetForegroundWindow()
$fgPid = [uint32]0
$fgThread = [Win32Focus]::GetWindowThreadProcessId($fg, [ref]$fgPid)
$myThread = [Win32Focus]::GetCurrentThreadId()
[void][Win32Focus]::AttachThreadInput($myThread, $fgThread, $true)
[void][Win32Focus]::ShowWindow($target.Handle, 9)
if ($Maximize) { [void][Win32Focus]::ShowWindow($target.Handle, 3) }
[void][Win32Focus]::BringWindowToTop($target.Handle)
[void][Win32Focus]::SetForegroundWindow($target.Handle)
[void][Win32Focus]::AttachThreadInput($myThread, $fgThread, $false)

Start-Sleep -Milliseconds 700
$idx = $found.IndexOf($target)
Write-Output ("[focus] OK handle=0x{0:X} candidates={1} titleChars={2}" -f $target.Handle.ToInt64(), $found.Count, $target.Title.Length)
