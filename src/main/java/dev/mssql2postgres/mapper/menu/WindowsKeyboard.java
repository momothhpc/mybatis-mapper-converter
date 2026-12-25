package dev.mssql2postgres.mapper.menu;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import java.io.IOException;
import java.io.Reader;

/**
 * Reads what is typed in a Windows console as Unicode. System.in goes through the code page of the console, and Windows
 * returns no accented letters there when that is UTF-8, so a folder such as "Dự án" could not be entered.
 */
final class WindowsKeyboard extends Reader {

    private static final int STANDARD_INPUT = -10;
    private static final char CTRL_Z = '\u001A';

    private interface Kernel32 extends StdCallLibrary {
        Pointer GetStdHandle(int device);

        boolean GetConsoleMode(Pointer console, IntByReference mode);

        boolean ReadConsole(Pointer console, char[] buffer, int length, IntByReference read, Pointer control);
    }

    private final Kernel32 kernel32;
    private final Pointer console;

    private WindowsKeyboard(Kernel32 kernel32, Pointer console) {
        this.kernel32 = kernel32;
        this.console = console;
    }

    /** Null when standard input is not a console, such as a pipe, or when the machine does not let JNA load. */
    static WindowsKeyboard openOrNull() {
        try {
            Kernel32 kernel32 = Native.load("kernel32", Kernel32.class, W32APIOptions.UNICODE_OPTIONS);
            Pointer input = kernel32.GetStdHandle(STANDARD_INPUT);
            return kernel32.GetConsoleMode(input, new IntByReference()) ? new WindowsKeyboard(kernel32, input) : null;
        } catch (LinkageError e) {
            return null;
        }
    }

    @Override
    public int read(char[] target, int offset, int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        char[] buffer = new char[length];
        IntByReference read = new IntByReference();
        if (!kernel32.ReadConsole(console, buffer, length, read, null)) {
            throw new IOException("Không đọc được bàn phím.");
        }
        int count = read.getValue();
        if (count == 0 || buffer[0] == CTRL_Z) {
            return -1;
        }
        System.arraycopy(buffer, 0, target, offset, count);
        return count;
    }

    @Override
    public void close() {
        // The console belongs to the window, not to this reader.
    }
}
