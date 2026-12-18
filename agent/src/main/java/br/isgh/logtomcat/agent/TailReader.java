package br.isgh.logtomcat.agent;

import java.io.ByteArrayOutputStream;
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

    /** @param maxScanBytes máximo de bytes lidos do fim do arquivo, mesmo que haja menos de n linhas */
    public TailReader(Charset charset, long maxScanBytes) {
        this.charset = charset;
        this.maxScanBytes = Math.max(1, maxScanBytes);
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

    /** Devolve os bytes do início da (n)-ésima linha, contada do fim, até o EOF. */
    private byte[] readRegion(RandomAccessFile raf, long size, int n, boolean[] truncated) throws IOException {
        // Quebra final não conta como separador de linha.
        long end = size;
        raf.seek(size - 1);
        if (raf.read() == '\n') {
            end = size - 1;
        }
        List<byte[]> blocks = new ArrayList<>();
        long pos = end;
        int found = 0;
        long start = 0;
        boolean done = false;
        long lidos = 0;
        while (pos > 0 && !done && lidos < maxScanBytes) {
            int len = (int) Math.min(Math.min(BLOCK, pos), maxScanBytes - lidos);
            lidos += len;
            pos -= len;
            byte[] buf = new byte[len];
            raf.seek(pos);
            raf.readFully(buf);
            blocks.add(buf);
            for (int i = len - 1; i >= 0; i--) {
                if (buf[i] == '\n' && ++found == n) {
                    start = pos + i + 1;
                    done = true;
                    break;
                }
            }
        }
        if (!done) {
            start = pos;
            truncated[0] = pos > 0;
        }
        long total = size - start;
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(total, Integer.MAX_VALUE - 8));
        // blocks estão em ordem inversa (último primeiro); reconstrói em ordem de arquivo
        long[] offsets = new long[blocks.size()];
        long p = end;
        for (int i = 0; i < blocks.size(); i++) {
            p -= blocks.get(i).length;
            offsets[i] = p;
        }
        for (int i = blocks.size() - 1; i >= 0; i--) {
            byte[] b = blocks.get(i);
            long off = offsets[i];
            int from = (int) Math.max(0, start - off);
            out.write(b, from, b.length - from);
        }
        if (end < size) {
            out.write('\n');
        }
        return out.toByteArray();
    }

    private String decode(byte[] bytes) throws IOException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
