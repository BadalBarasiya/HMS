package com.hotelmanagement.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Chooses how email leaves the application. The application always starts, with or without a mail server:
 * <ol>
 *   <li>SMTP configured (Spring Boot creates a JavaMailSender only when spring.mail.host is set): real mail.</li>
 *   <li>No SMTP, {@code app.mail.log-links=true}: development delivery to the log, explicit and labelled.</li>
 *   <li>No SMTP, nothing enabled: {@link UnavailableEmailSender}, which fails every send honestly.</li>
 * </ol>
 */
@Configuration
public class EmailConfig {

    private static final Logger log = LoggerFactory.getLogger(EmailConfig.class);

    @Bean
    public EmailSender emailSender(
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${app.mail.from:no-reply@localhost}") String from,
            @Value("${app.mail.log-links:false}") boolean logLinks) {
        return choose(mailSender.getIfAvailable(), from, logLinks);
    }

    static EmailSender choose(JavaMailSender smtp, String from, boolean developmentLogDelivery) {
        if (smtp != null) {
            return new SmtpEmailSender(smtp, from);
        }
        if (developmentLogDelivery) {
            log.warn("No SMTP server configured: emails go to the log (app.mail.log-links=true). Development only.");
            return new DevelopmentLogEmailSender();
        }
        log.warn("No SMTP server configured and development delivery is off: verification emails cannot be "
                + "delivered. Set SPRING_MAIL_HOST (or MAIL_LOG_LINKS=true for development).");
        return new UnavailableEmailSender();
    }
}
