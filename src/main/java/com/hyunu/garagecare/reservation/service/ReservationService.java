package com.hyunu.garagecare.reservation.service;

import com.hyunu.garagecare.maintenance.domain.MaintenanceItem;
import com.hyunu.garagecare.maintenance.dto.MaintenanceItemOptionResponse;
import com.hyunu.garagecare.maintenance.exception.InactiveMaintenanceItemException;
import com.hyunu.garagecare.maintenance.exception.MaintenanceItemNotFoundException;
import com.hyunu.garagecare.maintenance.repository.MaintenanceItemRepository;
import com.hyunu.garagecare.member.domain.Member;
import com.hyunu.garagecare.member.exception.MemberNotFoundException;
import com.hyunu.garagecare.member.repository.MemberRepository;
import com.hyunu.garagecare.reservation.domain.Reservation;
import com.hyunu.garagecare.reservation.domain.ReservationItem;
import com.hyunu.garagecare.reservation.domain.ReservationStatus;
import com.hyunu.garagecare.reservation.dto.ReservationCreateRequest;
import com.hyunu.garagecare.reservation.dto.ReservationDetailResponse;
import com.hyunu.garagecare.reservation.dto.ReservationListResponse;
import com.hyunu.garagecare.reservation.dto.admin.AdminReservationDetailResponse;
import com.hyunu.garagecare.reservation.dto.admin.AdminReservationListResponse;
import com.hyunu.garagecare.reservation.exception.*;
import com.hyunu.garagecare.reservation.repository.ReservationRepository;
import com.hyunu.garagecare.reservation.repository.ReservationStatusCountView;
import com.hyunu.garagecare.vehicle.domain.Vehicle;
import com.hyunu.garagecare.vehicle.dto.VehicleOptionResponse;
import com.hyunu.garagecare.vehicle.exception.VehicleNotFoundException;
import com.hyunu.garagecare.vehicle.repository.VehicleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.LinkedHashMap;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReservationService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private final ReservationRepository reservationRepository;
    private final MemberRepository memberRepository;
    private final VehicleRepository vehicleRepository;
    private final MaintenanceItemRepository maintenanceItemRepository;

    @Transactional
    public Long createReservation(
            Long memberId,
            ReservationCreateRequest request
    ) {

        Member member = findMember(memberId);
        Vehicle vehicle = findVehicle(request.getVehicleId());

        validateVehicleOwnership(member, vehicle);
        validateReservationDateTime(request);
        validateDuplicateVehicleReservation(
                vehicle.getId(),
                request
        );

        List<Long> maintenanceItemIds =
                request.getMaintenanceItemIds();

        validateMaintenanceItemIds(maintenanceItemIds);

        List<MaintenanceItem> maintenanceItems =
                findMaintenanceItems(maintenanceItemIds);

        validateActiveMaintenanceItems(maintenanceItems);

        Reservation reservation = Reservation.create(
                        member,
                        vehicle,
                        request.getReservationDate(),
                        request.getReservationTime()
        );

        reservation.recordRequestNote(
                request.getRequestNote()
        );

        addReservationItems(
                reservation,
                maintenanceItems
        );

        Reservation savedReservation = reservationRepository.saveAndFlush(reservation);

        return savedReservation.getId();
    }

    public Page<ReservationListResponse> getReservations(
            Long memberId,
            int page
    ) {
        Pageable pageable = PageRequest.of(
                page,
                DEFAULT_PAGE_SIZE,
                Sort.by(
                        Sort.Order.desc("reservationDate"),
                        Sort.Order.desc("reservationTime")
                )
        );

        return reservationRepository
                .findByMemberId(memberId, pageable)
                .map(ReservationListResponse::from);
    }

    public Map<String, Long> getMemberReservationStatusCounts(
            Long memberId
    ) {
        Map<String, Long> counts = new LinkedHashMap<>();

        for (ReservationStatus status : ReservationStatus.values()) {
            counts.put(status.name(), 0L);
        }

        for (ReservationStatusCountView row :
                reservationRepository.countByStatusForMember(memberId)) {

            counts.put(
                    row.getStatus().name(),
                    row.getTotalCount()
            );
        }

        return counts;
    }

    public ReservationDetailResponse getReservationDetail(
            Long memberId,
            Long reservationId) {
        Reservation reservation = reservationRepository
                .findDetailById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        validateReservationOwnership(
                memberId,
                reservation
        );

        return ReservationDetailResponse.from(reservation);
    }

    @Transactional
    public void confirmAdminReservation(
            Long reservationId
    ) {
        Reservation reservation = reservationRepository
                .findById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        reservation.confirm();
    }

    @Transactional
    public void completeAdminReservation(
            Long reservationId
    ) {
        Reservation reservation = reservationRepository
                .findById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        reservation.complete();
    }

    @Transactional
    public void cancelAdminReservation(Long reservationId) {

        Reservation reservation = reservationRepository
                .findById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        if (reservation.getStatus() != ReservationStatus.PENDING) {
            throw new AdminReservationCancellationNotAllowedException();
        }

        reservation.cancel();
    }

    public List<VehicleOptionResponse> getMemberVehicles(Long memberId) {
        return vehicleRepository.findAllByMemberId(memberId)
                .stream()
                .map(VehicleOptionResponse::from)
                .toList();
    }

    public List<MaintenanceItemOptionResponse> getActiveMaintenanceItems() {
        return maintenanceItemRepository.findAllByActiveTrue()
                .stream()
                .map(MaintenanceItemOptionResponse::from)
                .toList();
    }

    public Page<AdminReservationListResponse> getAdminReservations(
            int page
    ) {
        Pageable pageable = PageRequest.of(
                page,
                DEFAULT_PAGE_SIZE,
                Sort.by(
                        Sort.Order.desc("reservationDate"),
                        Sort.Order.desc("reservationTime")
                )
        );

        return reservationRepository
                .findAll(pageable)
                .map(AdminReservationListResponse::from);
    }

    public AdminReservationDetailResponse getAdminReservationDetail(
            Long reservationId
    ) {
        Reservation reservation = reservationRepository
                .findDetailById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        return AdminReservationDetailResponse.from(reservation);
    }

    private Member findMember(Long memberId) {
        return memberRepository.findById(memberId).orElseThrow(MemberNotFoundException::new);
    }

    private Vehicle findVehicle(Long vehicleId) {
        if (vehicleId == null) {
            throw new VehicleNotFoundException();
        }

        return vehicleRepository.findById(vehicleId)
                .orElseThrow(VehicleNotFoundException::new);
    }

    private void validateVehicleOwnership(
            Member member,
            Vehicle vehicle
    ) {
        if (!vehicle.isOwnedBy(member.getId())) {
            throw new UnauthorizedVehicleAccessException();
        }
    }

    private void validateMaintenanceItemIds(
            List<Long> maintenanceItemIds
    ) {
        if (maintenanceItemIds == null || maintenanceItemIds.isEmpty()) {
            throw new EmptyMaintenanceItemException();
        }

        if (new HashSet<>(maintenanceItemIds).size() != maintenanceItemIds.size()) {
            throw new DuplicateMaintenanceItemException();
        }
    }

    private List<MaintenanceItem> findMaintenanceItems(List<Long> maintenanceItemIds) {
        List<MaintenanceItem> maintenanceItems =
                maintenanceItemRepository.findAllById(
                        maintenanceItemIds
                );

        if (maintenanceItems.size() != maintenanceItemIds.size()) {
            throw new MaintenanceItemNotFoundException();
        }

        return maintenanceItems;
    }

    private void validateActiveMaintenanceItems(List<MaintenanceItem> maintenanceItems) {
        boolean containsInactiveItem =
                maintenanceItems.stream().anyMatch(
                                maintenanceItem ->
                                        !maintenanceItem.isActive()
                );

        if (containsInactiveItem) {
            throw new InactiveMaintenanceItemException();
        }
    }

    private void addReservationItems(
            Reservation reservation,
            List<MaintenanceItem> maintenanceItems
    ) {
        for (MaintenanceItem maintenanceItem : maintenanceItems) {
            ReservationItem reservationItem =
                    ReservationItem.create(
                            maintenanceItem
                    );

            reservation.addReservationItem(
                    reservationItem
            );
        }
    }

    @Transactional
    public void cancelReservation(
            Long memberId,
            Long reservationId
    ) {
        Reservation reservation = reservationRepository
                .findDetailById(reservationId)
                .orElseThrow(ReservationNotFoundException::new);

        validateReservationOwnership(
                memberId,
                reservation
        );

        reservation.cancel();
    }

    private void validateReservationOwnership(
            Long memberId,
            Reservation reservation
    ) {

        if (!reservation.getMember()
                .getId()
                .equals(memberId)) {

            throw new UnauthorizedReservationAccessException();
        }
    }

    private void validateReservationDateTime(
            ReservationCreateRequest request
    ) {
        if (request.getReservationDate() == null
                || request.getReservationTime() == null) {
            throw new InvalidReservationDateTimeException();
        }

        LocalDateTime requestedDateTime = LocalDateTime.of(
                request.getReservationDate(),
                request.getReservationTime()
        );

        if (requestedDateTime.isBefore(LocalDateTime.now())) {
            throw new InvalidReservationDateTimeException();
        }
    }

    private void validateDuplicateVehicleReservation(
            Long vehicleId,
            ReservationCreateRequest request
    ) {
        boolean exists = reservationRepository
                .existsByVehicleIdAndReservationDateAndReservationTimeAndStatusNot(
                        vehicleId,
                        request.getReservationDate(),
                        request.getReservationTime(),
                        ReservationStatus.CANCELED
                );

        if (exists) {
            throw new DuplicateVehicleReservationException();
        }
    }
}