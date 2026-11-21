package com.hyunu.garagecare.reservation.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
public class AdminReservationCancellationNotAllowedException
        extends RuntimeException {

    public AdminReservationCancellationNotAllowedException() {
        super("대기 중인 예약만 관리자가 취소할 수 있습니다.");
    }
}
