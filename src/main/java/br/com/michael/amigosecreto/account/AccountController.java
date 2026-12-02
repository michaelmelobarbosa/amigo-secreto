package br.com.michael.amigosecreto.account;

import br.com.michael.amigosecreto.common.RuleViolationException;
import br.com.michael.amigosecreto.common.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Configurações da conta autenticada do organizador ({@code /app/account}).
 */
@Controller
@RequestMapping("/app/account")
public class AccountController {

    private final AccountService accountService;
    private final SecurityContextRepository securityContextRepository =
            new HttpSessionSecurityContextRepository();

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping
    public String viewAccount(@AuthenticationPrincipal AccountPrincipal principal, Model model) {
        Account account = accountService.getById(principal.getId());
        populateModel(
                model,
                account,
                new UpdateProfileForm(account.getName()),
                new ChangePasswordForm(null, null),
                new DeleteAccountForm(null));
        return "app/account";
    }

    @PostMapping("/profile")
    public String updateProfile(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @ModelAttribute("profileForm") UpdateProfileForm profileForm,
            BindingResult bindingResult,
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            Account account = accountService.getById(principal.getId());
            populateModel(
                    model,
                    account,
                    profileForm,
                    new ChangePasswordForm(null, null),
                    new DeleteAccountForm(null));
            return "app/account";
        }

        Account updated = accountService.updateName(principal.getId(), profileForm.name());
        refreshAuthentication(updated, authentication, request, response);
        redirectAttributes.addFlashAttribute("message", "Nome atualizado.");
        return "redirect:/app/account";
    }

    @PostMapping("/password")
    public String changePassword(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @ModelAttribute("passwordForm") ChangePasswordForm passwordForm,
            BindingResult bindingResult,
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            Account account = accountService.getById(principal.getId());
            populateModel(
                    model,
                    account,
                    new UpdateProfileForm(account.getName()),
                    passwordForm,
                    new DeleteAccountForm(null));
            return "app/account";
        }

        try {
            Account updated = accountService.changePassword(
                    principal.getId(),
                    passwordForm.currentPassword(),
                    passwordForm.newPassword());
            refreshAuthentication(updated, authentication, request, response);
            redirectAttributes.addFlashAttribute("message", "Senha atualizada.");
            return "redirect:/app/account";
        } catch (RuleViolationException exception) {
            Account account = accountService.getById(principal.getId());
            model.addAttribute("passwordError", exception.getMessage());
            populateModel(
                    model,
                    account,
                    new UpdateProfileForm(account.getName()),
                    new ChangePasswordForm(null, null),
                    new DeleteAccountForm(null));
            return "app/account";
        }
    }

    @PostMapping("/delete")
    public String deleteAccount(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @ModelAttribute("deleteForm") DeleteAccountForm deleteForm,
            BindingResult bindingResult,
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response,
            Model model) {
        if (bindingResult.hasErrors()) {
            Account account = accountService.getById(principal.getId());
            populateModel(
                    model,
                    account,
                    new UpdateProfileForm(account.getName()),
                    new ChangePasswordForm(null, null),
                    deleteForm);
            return "app/account";
        }

        try {
            accountService.deleteAccount(principal.getId(), deleteForm.currentPassword());
            new SecurityContextLogoutHandler().logout(request, response, authentication);
            return "redirect:/login?deleted";
        } catch (RuleViolationException exception) {
            Account account = accountService.getById(principal.getId());
            model.addAttribute("deleteError", exception.getMessage());
            populateModel(
                    model,
                    account,
                    new UpdateProfileForm(account.getName()),
                    new ChangePasswordForm(null, null),
                    new DeleteAccountForm(null));
            return "app/account";
        }
    }

    private void refreshAuthentication(
            Account updated,
            Authentication currentAuth,
            HttpServletRequest request,
            HttpServletResponse response) {
        AccountPrincipal refreshedPrincipal = AccountPrincipal.from(updated);
        UsernamePasswordAuthenticationToken refreshedAuth =
                UsernamePasswordAuthenticationToken.authenticated(
                        refreshedPrincipal,
                        currentAuth != null ? currentAuth.getCredentials() : null,
                        refreshedPrincipal.getAuthorities());
        if (currentAuth != null) {
            refreshedAuth.setDetails(currentAuth.getDetails());
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(refreshedAuth);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    private static void populateModel(
            Model model,
            Account account,
            UpdateProfileForm profileForm,
            ChangePasswordForm passwordForm,
            DeleteAccountForm deleteForm) {
        model.addAttribute("accountEmail", account.getEmail());
        model.addAttribute("accountName", account.getName());
        if (!model.containsAttribute("profileForm")) {
            model.addAttribute("profileForm", profileForm);
        }
        if (!model.containsAttribute("passwordForm")) {
            model.addAttribute("passwordForm", passwordForm);
        }
        if (!model.containsAttribute("deleteForm")) {
            model.addAttribute("deleteForm", deleteForm);
        }
    }
}
