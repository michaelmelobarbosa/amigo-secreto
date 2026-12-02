package br.com.michael.amigosecreto.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Fluxos públicos de autenticação do organizador: cadastro, confirmação de
 * e-mail, login e recuperação de senha.
 */
@Controller
public class AuthController {

    private final AccountService accountService;

    public AuthController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping("/register")
    public String registerForm(Authentication authentication, Model model) {
        if (isAuthenticated(authentication)) {
            return "redirect:/app";
        }
        model.addAttribute("form", new RegisterForm(null, null, null));
        return "auth/register";
    }

    @PostMapping("/register")
    public String register(
            @Valid @ModelAttribute("form") RegisterForm form,
            BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            return "auth/register";
        }
        accountService.register(form.name(), form.email(), form.password());
        return "redirect:/login?registered";
    }

    @GetMapping("/verify-email")
    public String verifyEmail(
            @RequestParam(name = "token", required = false) String token,
            Model model) {
        boolean verified = accountService.verifyEmail(token);
        model.addAttribute("verified", verified);
        model.addAttribute("resendForm", new EmailForm(null));
        return "auth/verify-email";
    }

    @PostMapping("/verify-email/resend")
    public String resendVerification(
            @Valid @ModelAttribute("resendForm") EmailForm form,
            BindingResult bindingResult,
            Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("unverified", true);
            return "auth/login";
        }
        accountService.resendVerificationEmail(form.email());
        return "redirect:/login?resent";
    }

    @GetMapping("/login")
    public String loginForm(
            Authentication authentication,
            HttpServletRequest request,
            Model model) {
        if (isAuthenticated(authentication)) {
            return "redirect:/app";
        }
        model.addAttribute("loginError", hasParam(request, "error"));
        model.addAttribute("unverified", hasParam(request, "unverified"));
        model.addAttribute("registered", hasParam(request, "registered"));
        model.addAttribute("resent", hasParam(request, "resent"));
        model.addAttribute("reset", hasParam(request, "reset"));
        model.addAttribute("loggedOut", hasParam(request, "logout"));
        model.addAttribute("deleted", hasParam(request, "deleted"));
        model.addAttribute("resendForm", new EmailForm(null));
        return "auth/login";
    }

    @GetMapping("/forgot-password")
    public String forgotPasswordForm(HttpServletRequest request, Model model) {
        model.addAttribute("sent", hasParam(request, "sent"));
        model.addAttribute("form", new EmailForm(null));
        return "auth/forgot-password";
    }

    @PostMapping("/forgot-password")
    public String forgotPassword(
            @Valid @ModelAttribute("form") EmailForm form,
            BindingResult bindingResult,
            Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("sent", false);
            return "auth/forgot-password";
        }
        accountService.requestPasswordReset(form.email());
        return "redirect:/forgot-password?sent";
    }

    @GetMapping("/reset-password")
    public String resetPasswordForm(
            @RequestParam(name = "token", required = false) String token,
            Model model) {
        boolean tokenValid = accountService.isPasswordResetTokenValid(token);
        model.addAttribute("tokenInvalid", !tokenValid);
        model.addAttribute("form", new ResetPasswordForm(token, null));
        return "auth/reset-password";
    }

    @PostMapping("/reset-password")
    public String resetPassword(
            @Valid @ModelAttribute("form") ResetPasswordForm form,
            BindingResult bindingResult,
            Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute(
                    "tokenInvalid", !accountService.isPasswordResetTokenValid(form.token()));
            return "auth/reset-password";
        }
        boolean updated = accountService.resetPassword(form.token(), form.password());
        if (!updated) {
            model.addAttribute("tokenInvalid", true);
            return "auth/reset-password";
        }
        return "redirect:/login?reset";
    }

    private static boolean hasParam(HttpServletRequest request, String name) {
        return request.getParameterMap().containsKey(name);
    }

    private static boolean isAuthenticated(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }
}
