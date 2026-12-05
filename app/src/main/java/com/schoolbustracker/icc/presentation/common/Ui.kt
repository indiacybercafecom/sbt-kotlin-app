package com.schoolbustracker.icc.presentation.common

import android.content.Context
import android.view.View
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.ViewStateBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.di.appContainer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

inline fun <reified VM : ViewModel> Fragment.appViewModels(noinline create: (AppContainer) -> VM) =
    viewModels<VM> { viewModelFactory { initializer { create(requireContext().appContainer) } } }

val Fragment.container: AppContainer get() = requireContext().appContainer

/** Collects [flow] while the view is at least STARTED; listeners stop with the view. */
fun <T> Fragment.collectWhileStarted(flow: Flow<T>, block: suspend (T) -> Unit) {
    viewLifecycleOwner.lifecycleScope.launch {
        viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.collect { block(it) } }
    }
}

fun Fragment.snack(message: String, long: Boolean = false) {
    val v = view ?: return
    Snackbar.make(v, message, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT).show()
}

fun Fragment.snack(@StringRes res: Int) = snack(getString(res))

fun Context.confirm(
    title: String,
    message: String,
    positive: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
) {
    MaterialAlertDialogBuilder(this)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(positive) { _, _ -> onConfirm() }
        .show()
        .also { d ->
            if (destructive) d.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                ?.setTextColor(getColor(R.color.sbt_danger))
        }
}

/** Shared loading / empty / error presenter for the `view_state` include. */
class StateView(private val b: ViewStateBinding) {
    fun loading() {
        b.root.isVisible = true
        b.stateProgress.isVisible = true
        b.stateGroup.isVisible = false
    }

    fun empty(title: String, message: String? = null, actionLabel: String? = null, action: (() -> Unit)? = null) =
        show(R.drawable.ic_info, title, message, actionLabel, action)

    fun error(message: String, retry: (() -> Unit)?) =
        show(R.drawable.ic_cloud_off, b.root.context.getString(R.string.state_error_title), message, b.root.context.getString(R.string.retry), retry)

    fun hide() { b.root.isVisible = false }

    private fun show(icon: Int, title: String, message: String?, actionLabel: String?, action: (() -> Unit)?) {
        b.root.isVisible = true
        b.stateProgress.isVisible = false
        b.stateGroup.isVisible = true
        b.stateIcon.setImageResource(icon)
        b.stateTitle.text = title
        b.stateMessage.text = message
        b.stateMessage.isVisible = !message.isNullOrBlank()
        b.stateAction.isVisible = action != null && actionLabel != null
        b.stateAction.text = actionLabel
        b.stateAction.setOnClickListener { action?.invoke() }
    }
}

fun View.visibleIf(condition: Boolean) { isVisible = condition }
