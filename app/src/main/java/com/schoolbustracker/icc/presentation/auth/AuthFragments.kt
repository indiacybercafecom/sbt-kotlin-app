package com.schoolbustracker.icc.presentation.auth

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.fragment.findNavController
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentForgotPasswordBinding
import com.schoolbustracker.icc.databinding.FragmentLoadingBinding
import com.schoolbustracker.icc.databinding.FragmentLoginBinding
import com.schoolbustracker.icc.databinding.FragmentRegisterBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.logic.Validators
import com.schoolbustracker.icc.domain.models.PublicInstitution
import com.schoolbustracker.icc.domain.repositories.RegistrationInput
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.container
import com.schoolbustracker.icc.utils.ErrorMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class LoadingFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FragmentLoadingBinding.inflate(inflater, container, false).root
}

data class FormState(val busy: Boolean = false, val error: Throwable? = null, val done: Boolean = false)

class LoginViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(FormState())
    val state: StateFlow<FormState> = _state

    fun login(email: String, password: String) = run { c.authRepository.signIn(email, password) }
    fun google(idTokenProvider: suspend () -> String) = run { c.authRepository.signInWithGoogle(idTokenProvider()) }

    private fun run(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.value = FormState(busy = true)
        viewModelScope.launch {
            _state.value = try { block(); FormState(done = true) } catch (e: Exception) { FormState(error = e) }
        }
    }
}

class LoginFragment : Fragment() {
    private var _b: FragmentLoginBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { LoginViewModel(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentLoginBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.email.doAfterTextChanged { b.emailLayout.error = null }
        b.password.doAfterTextChanged { b.passwordLayout.error = null }
        b.password.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { submit(); true } else false }
        b.login.setOnClickListener { submit() }
        b.google.setOnClickListener {
            if (!container.connectivity.isOnline) { showError(getString(R.string.error_network)); return@setOnClickListener }
            val activity = requireActivity()
            vm.google { GoogleSignIn.requestIdToken(activity) }
        }
        b.forgot.setOnClickListener { findNavController().navigate(R.id.forgot, Bundle().apply { putString("email", b.email.text?.toString()) }) }
        b.createAccount.setOnClickListener { findNavController().navigate(R.id.register) }
        collectWhileStarted(vm.state) { s ->
            b.progress.visibility = if (s.busy || s.done) View.VISIBLE else View.INVISIBLE
            b.login.isEnabled = !s.busy && !s.done
            b.google.isEnabled = !s.busy && !s.done
            if (s.error != null) showError(ErrorMessages.of(requireContext(), s.error)) else b.error.isVisible = false
        }
    }

    private fun submit() {
        val email = b.email.text?.toString().orEmpty().trim()
        val pass = b.password.text?.toString().orEmpty()
        var ok = true
        if (!Validators.isValidEmail(email)) { b.emailLayout.error = getString(R.string.error_email_invalid); ok = false }
        if (pass.isEmpty()) { b.passwordLayout.error = getString(R.string.error_password_required); ok = false }
        if (!ok) return
        if (!container.connectivity.isOnline) { showError(getString(R.string.error_network)); return }
        vm.login(email, pass)
    }

    private fun showError(msg: String) { b.error.text = msg; b.error.isVisible = true }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class RegisterViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(FormState())
    val state: StateFlow<FormState> = _state
    private val _institutions = MutableStateFlow<List<PublicInstitution>?>(null)
    val institutions: StateFlow<List<PublicInstitution>?> = _institutions
    private val _institutionsError = MutableStateFlow<Throwable?>(null)
    val institutionsError: StateFlow<Throwable?> = _institutionsError

    init { loadInstitutions() }

    fun loadInstitutions() {
        _institutionsError.value = null
        viewModelScope.launch {
            try { _institutions.value = c.authRepository.listPublicInstitutions() } catch (e: Exception) { _institutionsError.value = e; _institutions.value = emptyList() }
        }
    }

    /** Creates the Auth account (unless completing a Google sign-in) and the pending `user` profile. */
    fun submit(completeProfile: Boolean, email: String, password: String, input: RegistrationInput) {
        if (_state.value.busy) return
        _state.value = FormState(busy = true)
        viewModelScope.launch {
            _state.value = try {
                if (!completeProfile && c.auth.currentUser == null) c.authRepository.createAccount(email, password)
                c.authRepository.createOwnProfile(input)
                FormState(done = true)
            } catch (e: Exception) { FormState(error = e) }
        }
    }
}

class RegisterFragment : Fragment() {
    private var _b: FragmentRegisterBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { RegisterViewModel(it) }
    private var selected: PublicInstitution? = null
    private var otherSelected = false
    private val completeProfile get() = arguments?.getBoolean("completeProfile") == true

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentRegisterBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val user = container.auth.currentUser
        if (completeProfile) {
            b.toolbar.setTitle(R.string.complete_profile_title)
            b.intro.setText(R.string.complete_profile_intro)
            b.passwordLayout.isVisible = false
            b.confirmLayout.isVisible = false
            b.email.setText(user?.email)
            b.email.isEnabled = false
            if (b.name.text.isNullOrEmpty()) b.name.setText(user?.displayName)
            b.toolbar.setNavigationIcon(R.drawable.ic_logout)
            b.toolbar.setNavigationOnClickListener { container.appScope.launch { container.logout(); GoogleSignIn.clear(requireContext().applicationContext) } }
        } else {
            b.toolbar.setNavigationOnClickListener { findNavController().navigateUp() }
        }
        listOf(b.name to b.nameLayout, b.email to b.emailLayout, b.password to b.passwordLayout, b.confirm to b.confirmLayout, b.phone to b.phoneLayout)
            .forEach { (field, layout) -> field.doAfterTextChanged { layout.error = null } }

        b.institution.setOnItemClickListener { parent, _, position, _ ->
            val item = parent.getItemAtPosition(position)
            b.institutionLayout.error = null
            if (item is PublicInstitution) { selected = item; otherSelected = false } else { selected = null; otherSelected = true }
            b.institutionOtherLayout.isVisible = otherSelected
        }
        collectWhileStarted(vm.institutions) { list ->
            if (list == null) { b.institutionLayout.helperText = getString(R.string.loading_institutions); return@collectWhileStarted }
            b.institutionLayout.helperText = getString(R.string.institution_helper)
            val items: List<Any> = list + getString(R.string.institution_not_listed)
            b.institution.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, items))
        }
        collectWhileStarted(vm.institutionsError) { e ->
            if (e != null) {
                b.institutionLayout.helperText = getString(R.string.institutions_unavailable)
            }
        }
        b.submit.setOnClickListener { submit() }
        collectWhileStarted(vm.state) { s ->
            b.progress.visibility = if (s.busy) View.VISIBLE else View.INVISIBLE
            b.submit.isEnabled = !s.busy && !s.done
            b.error.isVisible = s.error != null
            b.error.text = s.error?.let { ErrorMessages.of(requireContext(), it) }
        }
    }

    private fun submit() {
        val name = b.name.text?.toString().orEmpty().trim()
        val email = b.email.text?.toString().orEmpty().trim()
        val pass = b.password.text?.toString().orEmpty()
        val confirm = b.confirm.text?.toString().orEmpty()
        val phone = b.phone.text?.toString().orEmpty().trim()
        val otherName = b.institutionOther.text?.toString().orEmpty().trim()
        var ok = true
        if (!Validators.isValidName(name)) { b.nameLayout.error = getString(R.string.error_name); ok = false }
        if (!Validators.isValidEmail(email)) { b.emailLayout.error = getString(R.string.error_email_invalid); ok = false }
        if (!completeProfile) {
            Validators.passwordProblem(pass)?.let { b.passwordLayout.error = it; ok = false }
            if (pass != confirm) { b.confirmLayout.error = getString(R.string.error_password_mismatch); ok = false }
        }
        if (!Validators.isValidPhone(phone)) { b.phoneLayout.error = getString(R.string.error_phone); ok = false }
        if (selected == null && !(otherSelected && otherName.length >= 3)) {
            if (otherSelected) b.institutionOtherLayout.error = getString(R.string.error_institution_name)
            else b.institutionLayout.error = getString(R.string.error_institution)
            ok = false
        }
        if (!b.terms.isChecked) { b.error.text = getString(R.string.error_terms); b.error.isVisible = true; ok = false }
        if (!ok) return
        if (!container.connectivity.isOnline) { b.error.text = getString(R.string.error_network); b.error.isVisible = true; return }
        vm.submit(
            completeProfile, email, pass,
            RegistrationInput(
                name = name, email = email, phone = phone,
                requestedInstitutionId = selected?.id,
                requestedInstitutionName = selected?.name ?: otherName,
                studentCode = b.studentCode.text?.toString(),
                address = b.address.text?.toString(),
            ),
        )
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class ForgotPasswordFragment : Fragment() {
    private var _b: FragmentForgotPasswordBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { ForgotViewModel(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentForgotPasswordBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.toolbar.setNavigationOnClickListener { findNavController().navigateUp() }
        if (savedInstanceState == null) arguments?.getString("email")?.let { b.email.setText(it) }
        b.email.doAfterTextChanged { b.emailLayout.error = null }
        b.send.setOnClickListener {
            val email = b.email.text?.toString().orEmpty().trim()
            if (!Validators.isValidEmail(email)) { b.emailLayout.error = getString(R.string.error_email_invalid); return@setOnClickListener }
            vm.send(email)
        }
        collectWhileStarted(vm.state) { s ->
            b.progress.visibility = if (s.busy) View.VISIBLE else View.INVISIBLE
            b.send.isEnabled = !s.busy
            b.result.isVisible = s.error != null || s.done
            when {
                s.error != null -> {
                    b.result.text = ErrorMessages.of(requireContext(), s.error)
                    b.result.setTextColor(requireContext().getColor(R.color.sbt_danger))
                    b.send.setText(R.string.try_again)
                }
                s.done -> {
                    b.result.setText(R.string.reset_sent)
                    b.result.setTextColor(requireContext().getColor(R.color.sbt_success))
                    b.send.setText(R.string.resend_link)
                }
            }
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class ForgotViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(FormState())
    val state: StateFlow<FormState> = _state
    fun send(email: String) {
        _state.value = FormState(busy = true)
        viewModelScope.launch {
            _state.value = try { c.authRepository.sendPasswordReset(email); FormState(done = true) } catch (e: Exception) { FormState(error = e) }
        }
    }
}
