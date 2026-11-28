package com.hyunu.garagecare.admin.reservation.controller;

import com.hyunu.garagecare.reservation.dto.admin.AdminReservationListResponse;
import com.hyunu.garagecare.reservation.service.ReservationService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequiredArgsConstructor
@RequestMapping("/admin/reservations")
public class AdminReservationController {

    private final ReservationService reservationService;

    @GetMapping
    public String reservations(
            @RequestParam(defaultValue = "0") int page,
            Model model
    ) {
        Page<AdminReservationListResponse> reservations =
                reservationService.getAdminReservations(page);

        model.addAttribute(
                "reservations",
                reservations
        );

        return "admin/reservation/list";
    }

    @GetMapping("/{reservationId}")
    public String reservationDetail(
            @PathVariable Long reservationId,
            Model model
    ) {
        model.addAttribute(
                "reservation",
                reservationService.getAdminReservationDetail(
                        reservationId
                )
        );

        return "admin/reservation/detail";
    }

    @PostMapping("/{reservationId}/confirm")
    public String confirmReservation(
            @PathVariable Long reservationId
    ) {
        reservationService.confirmAdminReservation(
                reservationId
        );

        return "redirect:/admin/reservations/" + reservationId;
    }

    @PostMapping("/{reservationId}/complete")
    public String completeReservation(
            @PathVariable Long reservationId
    ) {
        reservationService.completeAdminReservation(
                reservationId
        );

        return "redirect:/admin/reservations/" + reservationId;
    }

    @PostMapping("/{reservationId}/cancel")
    public String cancelReservation(
            @PathVariable Long reservationId
    ) {

        reservationService.cancelAdminReservation(reservationId);

        return "redirect:/admin/reservations/" + reservationId;
    }

}
