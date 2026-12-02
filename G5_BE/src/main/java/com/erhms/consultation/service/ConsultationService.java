package com.erhms.consultation.service;

import com.erhms.consultation.dto.ConsultationDtos.Input;
import com.erhms.consultation.dto.ConsultationDtos.Receipt;
import com.erhms.consultation.entity.ConsultationRegistration;
import com.erhms.consultation.repository.ConsultationRegistrationRepository;
import com.erhms.workspace.EnrollmentCourses;
import com.erhms.workspace.TrainingWorkflows;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConsultationService {

    private final ConsultationRegistrationRepository registrations;
    private final TrainingWorkflows training;

    public ConsultationService(ConsultationRegistrationRepository registrations, TrainingWorkflows training) {
        this.registrations = registrations;
        this.training = training;
    }

    @Transactional
    public Receipt register(Input input) {
        var registration = new ConsultationRegistration();
        registration.id = UUID.randomUUID();
        registration.fullName = input.fullName();
        registration.phone = input.phone();
        registration.email = input.email();
        registration.contactTime = input.contactTime();
        registration.description = input.description();
        registration.createdDate = Instant.now();
        registration.programName = EnrollmentCourses.currentName(input.programName());
        registrations.saveAndFlush(registration);
        training.notifyNewConsultation(registration.id, registration.fullName, registration.programName);
        return new Receipt(registration.id, registration.fullName, registration.createdDate);
    }
}
