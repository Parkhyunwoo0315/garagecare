package com.hyunu.garagecare.global.operations;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

public final class ReservationWriteInterceptor implements HandlerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(ReservationWriteInterceptor.class);
    private static final String ADMITTED = ReservationWriteInterceptor.class.getName() + ".admitted";
    private final ReservationWriteGate gate;

    public ReservationWriteInterceptor(Path directory) {
        this.gate = new ReservationWriteGate(directory);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        switch (request.getMethod()) {
            case "GET", "HEAD", "OPTIONS": return true;
            default: break;
        }
        try {
            if (gate.enter()) {
                request.setAttribute(ADMITTED, Boolean.TRUE);
                return true;
            }
        } catch (IOException e) {
            log.error("Cannot read reservation write gate", e);
        }
        response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "예약 변경 접수가 일시 중지되었습니다.");
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception exception) throws IOException {
        if (Boolean.TRUE.equals(request.getAttribute(ADMITTED))) {
            request.removeAttribute(ADMITTED);
            gate.leave();
        }
    }
}
