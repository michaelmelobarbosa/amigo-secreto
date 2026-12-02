package br.com.michael.amigosecreto.common.security;

import br.com.michael.amigosecreto.account.AccountRepository;
import java.util.Locale;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Carrega a conta do organizador a partir do e-mail normalizado para a
 * autenticação do Spring Security.
 */
@Service
public class AccountUserDetailsService implements UserDetailsService {

    private final AccountRepository accountRepository;

    public AccountUserDetailsService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        if (username == null) {
            throw new UsernameNotFoundException("Conta não encontrada.");
        }
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new UsernameNotFoundException("Conta não encontrada.");
        }
        return accountRepository.findByEmail(normalized)
                .map(AccountPrincipal::from)
                .orElseThrow(() -> new UsernameNotFoundException("Conta não encontrada."));
    }
}
