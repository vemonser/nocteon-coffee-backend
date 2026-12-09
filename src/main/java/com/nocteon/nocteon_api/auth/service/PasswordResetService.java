package com.nocteon.nocteon_api.auth.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.nocteon.nocteon_api.auth.dto.request.ForgotPasswordRequest;
import com.nocteon.nocteon_api.auth.dto.request.ResetPasswordRequest;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.entity.VerificationCode;
import com.nocteon.nocteon_api.auth.enums.VerificationType;
import com.nocteon.nocteon_api.auth.exception.VerificationAttemptsExceededException;
import com.nocteon.nocteon_api.auth.repository.RefreshTokenRepository;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.repository.VerificationCodeRepository;
import com.nocteon.nocteon_api.common.email.EmailService;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidVerificationException;
import com.nocteon.nocteon_api.common.exception.user.PasswordMismatchException;
import com.nocteon.nocteon_api.common.util.OtpGenerator;
import com.nocteon.nocteon_api.common.util.PasswordValidator;


import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private final UserRepository userRepository;
    private final VerificationCodeRepository verificationCodeRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final PasswordValidator passwordValidator;

    @Value("${application.security.reset.token-expiry-minutes:10}")
    private int expiryMinutes;

    @Transactional
    public void forgotPassword(ForgotPasswordRequest request) {
        userRepository.findByEmail(normalizeEmail(request.getEmail()))
                .ifPresent(this::sendPasswordResetCode);
    }

    // The failed-attempt counter and the burn-the-code delete must survive the
    // exception that aborts this call, otherwise the transaction rolls the
    // guess back and the limit never advances.
    @Transactional(noRollbackFor = {
            InvalidVerificationException.class,
            VerificationAttemptsExceededException.class
    })
    public void resetPassword(ResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new PasswordMismatchException();
        }

        passwordValidator.validate(request.getNewPassword());

        User user = userRepository.findByEmail(normalizeEmail(request.getEmail()))
                .orElseThrow(InvalidVerificationException::new);

        VerificationCode code = verificationCodeRepository
                .findByUserIdAndTypeAndUsed(user.getId(), VerificationType.PASSWORD_RESET, false)
                .orElseThrow(InvalidVerificationException::new);

        if (code.getExpiresAt().isBefore(Instant.now())) {
            verificationCodeRepository.delete(code);
            throw new InvalidVerificationException();
        }

        if (!passwordEncoder.matches(request.getOtp(), code.getCodeHashed())) {
            code.setFailedAttempts(code.getFailedAttempts() + 1);
            if (code.getFailedAttempts() >= 5) {
                // This code is burned: delete it so even the right OTP cannot
                // rescue an attacker who already spent five guesses.
                verificationCodeRepository.delete(code);
                throw new VerificationAttemptsExceededException();
            }
            verificationCodeRepository.save(code);
            throw new InvalidVerificationException();
        }

        if (!user.isEnabled()) {
            throw new com.nocteon.nocteon_api.common.exception.account.AccountNotVerifiedException();
        }
        if (!user.isActive()) {
            throw new com.nocteon.nocteon_api.auth.exception.AccountDisabledException();
        }
        if (user.isLocked()) {
            throw new com.nocteon.nocteon_api.auth.exception.AccountLockedException();
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        // A password reset is an account-recovery action: invalidate every
        // session, including outstanding access tokens via tokenVersion.
        user.incrementTokenVersion();
        userRepository.save(user);

        verificationCodeRepository.delete(code);
        refreshTokenRepository.deleteByUserId(user.getId());
    }

    private void sendPasswordResetCode(User user) {
        verificationCodeRepository
                .findByUserIdAndTypeAndUsed(user.getId(), VerificationType.PASSWORD_RESET, false)
                .ifPresent(verificationCodeRepository::delete);

        String otp = OtpGenerator.generate();

        VerificationCode code = VerificationCode.builder()
                .user(user)
                .codeHashed(passwordEncoder.encode(otp))
                .type(VerificationType.PASSWORD_RESET)
                .expiresAt(Instant.now().plus(expiryMinutes, ChronoUnit.MINUTES))
                .used(false)
                .build();

        verificationCodeRepository.save(code);

        emailService.sendPasswordResetEmail(user.getEmail(), otp);
    }

    private String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}