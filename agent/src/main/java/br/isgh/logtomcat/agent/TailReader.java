package br.isgh.logtomcat.agent;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Lê as últimas N linhas de um arquivo sem carregá-lo inteiro (leitura em blocos do fim para o início). */
public final class TailReader {

    private static final int BLOCK = 64 * 1024;

    private final Charset charset;
    private final long maxScanBytes;

    /**
     * @param charset deve ser compatível com ASCII ({@code \n} == 0x0A), como UTF-8 e ISO-8859-1
     * @param maxScanBytes máximo de bytes lidos do fim do arquivo, mesmo que haja menos de n linhas.
     *     Pico de heap aproximado de 3x esse valor (bytes + String + linhas).
     */
    public TailReader(Charset charset, long maxScanBytes) {
        this.charset = charset;
        this.maxScanBytes = Math.min(Math.max(1, maxScanBytes), Integer.MAX_VALUE - 8);
    }

    public List<String> tail(Path file, int n) throws IOException {
        if (n <= 0) {
            return Collections.emptyList();
        }
        byte[] region;
        boolean truncated;
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            long size = raf.length();
            if (size == 0) {
                return Collections.emptyList();
            }
            boolean[] cut = new boolean[1];
            region = readRegion(raf, size, n, cut);
            truncated = cut[0];
        }
        String text = decode(region);
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\n", -1)));
        if (truncated && !lines.isEmpty()) {
            lines.remove(0); // primeira linha é parcial
        }
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1); // quebra final do arquivo
        }
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.endsWith("\r")) {
                lines.set(i, l.substring(0, l.length() - 1));
            }
        }
        return lines.size() > n ? new ArrayList<>(lines.subList(lines.size() - n, lines.size())) : lines;
    }

    /**
     * Devolve os bytes do início da n-ésima linha (contada do fim) até o EOF. Primeira passada: só localiza o
     * início, com um único buffer de 64 KiB reutilizado. Segunda: lê a região exata uma única vez.
     */
    private byte[] readRegion(RandomAccessFile raf, long size, int n, boolean[] truncated) throws IOException {
        // Quebra final não conta como separador de linha.
        long end = size;
        raf.seek(size - 1);
        if (raf.read() == '\n') {
            end = size - 1;
        }
        byte[] buf = new byte[BLOCK];
        long pos = end;
        int found = 0;
        long start = -1;
        long lidos = 0;
        while (pos > 0 && start < 0 && lidos < maxScanBytes) {
            int len = (int) Math.min(Math.min(BLOCK, pos), maxScanBytes - lidos);
            lidos += len;
            pos -= len;
            raf.seek(pos);
            raf.readFully(buf, 0, len);
            for (int i = len - 1; i >= 0; i--) {
                if (buf[i] == '\n' && ++found == n) {
                    start = pos + i + 1;
                    break;
                }
            }
        }
        if (start < 0) {
            start = pos;
            if (pos > 0) {
                raf.seek(pos - 1);
                truncated[0] = raf.read() != '\n'; // só é parcial se a região não começa no início de uma linha
            }
        }
        byte[] region = new byte[(int) (size - start)];
        raf.seek(start);
        raf.readFully(region);
        return region;
    }

    private String decode(byte[] bytes) throws IOException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
