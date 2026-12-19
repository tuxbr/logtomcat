package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Vale para TODA requisicao (o agente so serve /api): sem token configurado 503; IP fora da lista 403; token
 * Bearer errado 401; URI com ;parametros ou barra/ponto codificados 400. Nenhuma decisao usa o caminho bruto,
 * que o container decodifica e normaliza antes do roteamento.
 */
@Component
public class AccessFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";
    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    private final AgentProperties props;
    private final List<Rule> rules;

    public AccessFilter(AgentProperties props) {
        this.props = props;
        this.rules = parseRules(props.allowedIps());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (props.authToken().isEmpty()) {
            ApiErrors.write(response, 503, "NOT_CONFIGURED");
            return;
        }
        if (!ipAllowed(request.getRemoteAddr())) {
            ApiErrors.write(response, 403, "FORBIDDEN");
            return;
        }
        String header = request.getHeader("Authorization");
        byte[] expected = props.authToken().getBytes(StandardCharsets.UTF_8);
        if (header == null || !header.startsWith(BEARER)
                || !MessageDigest.isEqual(expected, header.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8))) {
            ApiErrors.write(response, 401, "UNAUTHORIZED");
            return;
        }
        if (ambiguous(request.getRequestURI())) {
            ApiErrors.write(response, 400, "BAD_REQUEST");
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * O contrato nunca usa ;parametros nem escapes no caminho: nomes de container/service do Docker sao
     * [a-zA-Z0-9_.-], que o backend nao codifica. Recusa-los evita que filtro e roteamento leiam caminhos diferentes.
     */
    private static boolean ambiguous(String rawUri) {
        return rawUri == null || rawUri.indexOf(';') >= 0 || rawUri.indexOf('%') >= 0;
    }

    private boolean ipAllowed(String remote) {
        if (rules.isEmpty()) {
            return true;
        }
        if (remote == null) {
            return false;
        }
        byte[] addr;
        try {
            // getRemoteAddr devolve sempre um literal: nao ha consulta de DNS
            addr = InetAddress.getByName(remote).getAddress();
        } catch (UnknownHostException e) {
            return false;
        }
        for (Rule rule : rules) {
            if (rule.matches(addr)) {
                return true;
            }
        }
        return false;
    }

    /** Le as regras uma vez; hostname ou regra malformada impede a subida (como nome duplicado). */
    private static List<Rule> parseRules(List<String> values) {
        List<Rule> parsed = new ArrayList<>();
        for (String value : values) {
            parsed.add(parseRule(value));
        }
        return List.copyOf(parsed);
    }

    private static Rule parseRule(String value) {
        int slash = value.indexOf('/');
        String ip = slash < 0 ? value : value.substring(0, slash);
        byte[] net = literal(ip);
        if (net == null) {
            throw invalid(value);
        }
        int bits = net.length * 8;
        if (slash >= 0) {
            String suffix = value.substring(slash + 1);
            if (!suffix.matches("\\d{1,3}")) {
                throw invalid(value);
            }
            bits = Integer.parseInt(suffix);
            if (bits > net.length * 8) {
                throw invalid(value);
            }
        }
        return new Rule(net, bits);
    }

    /** Bytes de um IPv4/IPv6 literal; null se nao for literal (hostname nunca e resolvido). */
    private static byte[] literal(String ip) {
        var v4 = IPV4.matcher(ip);
        if (v4.matches()) {
            for (int g = 1; g <= 4; g++) {
                if (Integer.parseInt(v4.group(g)) > 255) {
                    return null;
                }
            }
        } else if (!IPV6.matcher(ip).matches()) {
            return null;
        }
        try {
            // so chega aqui literal IPv4 ou texto com ':' (tratado como IPv6 literal, sem DNS)
            return InetAddress.getByName(ip).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static IllegalStateException invalid(String rule) {
        return new IllegalStateException(
                "Regra invalida em LOGAGENT_ALLOWED_IPS (use IP literal ou CIDR, sem hostname): " + rule);
    }

    private record Rule(byte[] net, int bits) {
        boolean matches(byte[] addr) {
            if (net.length != addr.length) {
                return false;
            }
            for (int i = 0; i < bits; i++) {
                int mask = 0x80 >> (i % 8);
                if ((net[i / 8] & mask) != (addr[i / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}
