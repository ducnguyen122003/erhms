package com.erhms.workspace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Command-line import of a learner list, e.g. (see IMPORT_HOC_VIEN.bat):
 * <pre>mvn spring-boot:run -Dspring-boot.run.profiles=import
 *   -Dspring-boot.run.arguments="--server.port=0 --erhms.import.students-file=D:\ds.xlsx"</pre>
 * Optional: --erhms.import.password (default 12312345), --erhms.import.starts-on=yyyy-MM-dd (default next Monday),
 * --erhms.import.class-size (default 30), --erhms.import.manager-email / accountant-email / it-email,
 * --erhms.import.equipment-group, --erhms.import.lecturer-domain, --erhms.import.dry-run=true.
 * Runs once, prints a report and stops the application.
 */
@Component
@ConditionalOnProperty(prefix = "erhms.import", name = "students-file")
class CohortImportRunner implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(CohortImportRunner.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private final CohortImportService service;
    private final Environment environment;
    private final ConfigurableApplicationContext context;

    CohortImportRunner(CohortImportService service, Environment environment, ConfigurableApplicationContext context) {
        this.service = service;
        this.environment = environment;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        int exitCode = 0;
        try {
            String startsOn = property("starts-on", "");
            var options = new CohortImportService.Options(
                    Path.of(property("students-file", "")),
                    property("password", "12312345"),
                    startsOn.isBlank() ? null : LocalDate.parse(startsOn),
                    Integer.parseInt(property("class-size", "30")),
                    property("manager-email", ""), property("accountant-email", ""), property("it-email", ""),
                    property("equipment-group", ""), property("lecturer-domain", ""),
                    Boolean.parseBoolean(property("dry-run", "false")));
            print(service.run(options), options);
        } catch (RuntimeException failure) {
            exitCode = 1;
            LOG.error("IMPORT THẤT BẠI – không có dữ liệu nào được ghi.\n{}", failure.getMessage());
        }
        if (Boolean.parseBoolean(property("exit", "true"))) {
            int code = exitCode;
            System.exit(SpringApplication.exit(context, () -> code));
        }
    }

    private String property(String name, String fallback) {
        return environment.getProperty("erhms.import." + name, fallback).strip();
    }

    private static void print(CohortImportService.Result result, CohortImportService.Options options) {
        if (result.alreadyImported()) {
            LOG.info("\n=== {} học viên trong file đã có trong hệ thống. Không thay đổi gì. ===", result.learners());
            return;
        }
        StringBuilder report = new StringBuilder();
        report.append("\n=== ").append(result.dryRun() ? "CHẠY THỬ (đã hoàn tác, không ghi dữ liệu)" : "IMPORT THÀNH CÔNG").append(" ===\n")
                .append("Học viên: ").append(result.learners()).append(" tài khoản (mật khẩu ").append(options.password()).append("), ")
                .append(result.learners()).append(" hợp đồng, ").append(result.assets()).append(" bộ kít đã bàn giao, ")
                .append(result.classes().size()).append(" lớp mới.\n\n");
        report.append(String.format("%-9s %-58s %-6s %-22s %-12s %-23s %4s %4s  %s%n", "Mã lớp", "Tên lớp", "Phòng", "Lịch", "Giờ", "Thời gian", "Buổi", "HV", "Giảng viên (đăng nhập)"));
        for (var row : result.classes()) {
            report.append(String.format("%-9s %-58s %-6s %-22s %-12s %-23s %4d %4d  %s <%s>%n", row.code(), row.name(), row.room().replace("Phòng ", ""),
                    row.weekdays(), row.time(), row.startsOn().format(DAY) + " – " + row.endsOn().format(DAY), row.sessions(), row.learners(),
                    row.lecturerName(), row.lecturerEmail()));
        }
        LOG.info(report.toString());
    }
}
