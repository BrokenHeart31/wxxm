param([string]$OutFile = "D:\wxxm\_logs\r4\windows.txt")
Add-Type @"
using System; using System.Runtime.InteropServices; using System.Text;
public class WList {
  public delegate bool CB(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] public static extern bool EnumWindows(CB cb, IntPtr l);
  [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern int GetWindowTextLength(IntPtr h);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
}
"@
$lines = New-Object System.Collections.ArrayList
$cb = [WList+CB]{
  param($h, $l)
  if ([WList]::IsWindowVisible($h)) {
    $n = [WList]::GetWindowTextLength($h)
    if ($n -gt 0) {
      $sb = New-Object System.Text.StringBuilder ($n + 1)
      [void][WList]::GetWindowText($h, $sb, $sb.Capacity)
      $pid32 = [uint32]0
      [void][WList]::GetWindowThreadProcessId($h, [ref]$pid32)
      $p = (Get-Process -Id $pid32 -ErrorAction SilentlyContinue).ProcessName
      [void]$lines.Add(("0x{0:X}|pid={1}|proc={2}|{3}" -f $h.ToInt64(), $pid32, $p, $sb.ToString()))
    }
  }
  return $true
}
[void][WList]::EnumWindows($cb, [IntPtr]::Zero)
[System.IO.File]::WriteAllLines($OutFile, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Output ("[list] {0} windows -> {1}" -f $lines.Count, $OutFile)
