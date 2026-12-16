using System;
using System.IO;
using System.IO.MemoryMappedFiles;
using System.Runtime.InteropServices;

// One bounded input per process. No document bytes or filenames go to disk.
internal static class AttachmentScan
{
    [DllImport("amsi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    private static extern int AmsiInitialize(string app, out IntPtr context);
    [DllImport("amsi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    private static extern int AmsiScanBuffer(IntPtr context, IntPtr buffer, uint size,
        string name, IntPtr session, out int result);
    [DllImport("amsi.dll")]
    private static extern void AmsiUninitialize(IntPtr context);

    private static int Main()
    {
        const int limit = 10 * 1024 * 1024;
        IntPtr context = IntPtr.Zero;
        try
        {
            if (AmsiInitialize("Wxxm.Attachment", out context) != 0 || context == IntPtr.Zero) return 2;
            using (var file = MemoryMappedFile.CreateNew(null, limit))
            using (var view = file.CreateViewAccessor())
            using (var input = Console.OpenStandardInput())
            {
                byte[] buffer = new byte[65536];
                int size = 0, n;
                while ((n = input.Read(buffer, 0, buffer.Length)) != 0)
                {
                    if (n > limit - size) return 2;
                    view.WriteArray(size, buffer, 0, n);
                    size += n;
                }
                if (size == 0) return 2;
                int result;
                int hr = AmsiScanBuffer(context, view.SafeMemoryMappedViewHandle.DangerousGetHandle(),
                    (uint)size, "attachment", IntPtr.Zero, out result);
                GC.KeepAlive(view);
                if (hr != 0) return 2;
                if (result == 0 || result == 1)
                {
                    Console.WriteLine("SCANNED " + size);
                    return 0;
                }
                return result >= 16384 ? 3 : 2;
            }
        }
        catch (Exception) { return 2; }
        finally { if (context != IntPtr.Zero) AmsiUninitialize(context); }
    }
}
