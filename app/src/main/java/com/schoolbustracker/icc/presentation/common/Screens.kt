package com.schoolbustracker.icc.presentation.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.DialogTextInputBinding
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.databinding.ItemFieldBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.utils.RenderMemo
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- events & actions

sealed interface UiEvent {
    data class Message(@StringRes val res: Int, val args: List<Any> = emptyList()) : UiEvent
    data class Failure(val error: Throwable) : UiEvent
    /** The screen's job is done (e.g. a form was saved): navigate back. */
    data object Done : UiEvent
}

/** Base for screens that perform writes: one action at a time, online-only, results as one-shot events. */
open class ActionViewModel(protected val c: AppContainer) : ViewModel() {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    protected fun emit(e: UiEvent) { _events.trySend(e) }

    /**
     * Runs a privileged write. Requires connectivity: Department/admin-type changes are never queued for later
     * (PRD §14), and Firestore would otherwise wait silently for the server acknowledgement.
     */
    protected fun action(@StringRes success: Int?, vararg args: Any, finish: Boolean = false, requireOnline: Boolean = true, block: suspend () -> Unit) {
        if (_busy.value) return
        if (requireOnline && !c.connectivity.isOnline) { emit(UiEvent.Message(R.string.action_requires_online)); return }
        _busy.value = true
        viewModelScope.launch {
            try {
                block()
                success?.let { emit(UiEvent.Message(it, args.toList())) }
                if (finish) emit(UiEvent.Done)
            } catch (e: Exception) {
                emit(UiEvent.Failure(e))
            } finally {
                _busy.value = false
            }
        }
    }
}

fun Fragment.bindEvents(vm: ActionViewModel, onDone: (() -> Unit)? = null) {
    collectWhileStarted(vm.events) { e ->
        when (e) {
            is UiEvent.Message -> snack(getString(e.res, *e.args.toTypedArray()), long = true)
            is UiEvent.Failure -> snack(ErrorMessages.of(requireContext(), e.error), long = true)
            UiEvent.Done -> onDone?.invoke() ?: findNavController().navigateUp()
        }
    }
}

val Fragment.granted: AccessState.Granted? get() = container.session.granted

// ---------------------------------------------------------------- list screen

/** Binds `fragment_list` (search, chips, list, state, fab). */
class ListScreen(val b: FragmentListBinding, onClick: (Row) -> Unit) {
    val adapter = RowAdapter(onClick)
    private val state = StateView(b.state)

    init {
        b.list.layoutManager = LinearLayoutManager(b.root.context)
        b.list.adapter = adapter
    }

    fun search(hint: String, onChange: (String) -> Unit) {
        b.searchLayout.isVisible = true
        b.searchLayout.hint = hint
        b.search.doAfterTextChanged { onChange(it?.toString().orEmpty()) }
    }

    /** Single-selection chips; [onSelect] receives the index. */
    fun chips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        b.chipsScroll.isVisible = true
        b.chips.removeAllViews()
        labels.forEachIndexed { i, label ->
            val chip = Chip(b.root.context).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = i == selected
                setOnClickListener { onSelect(i) }
            }
            b.chips.addView(chip)
        }
    }

    fun fab(label: String, @DrawableRes icon: Int = R.drawable.ic_add, onClick: () -> Unit) {
        b.fab.isVisible = true
        b.fab.text = label
        b.fab.setIconResource(icon)
        b.fab.setOnClickListener { onClick() }
    }

    fun summary(text: String?) {
        b.summary.isVisible = !text.isNullOrBlank()
        b.summary.text = text
    }

    fun render(
        ui: UiState<List<Row>>,
        emptyTitle: String,
        emptyMessage: String? = null,
        retry: (() -> Unit)? = null,
        emptyAction: Pair<String, () -> Unit>? = null,
    ) {
        when (ui) {
            UiState.Loading -> state.loading()
            is UiState.Error -> { adapter.submitList(emptyList()); state.error(ErrorMessages.of(b.root.context, ui.cause), retry) }
            is UiState.Success -> {
                adapter.submitList(ui.data)
                if (ui.data.isEmpty()) state.empty(emptyTitle, emptyMessage, emptyAction?.first, emptyAction?.second) else state.hide()
            }
        }
    }
}

// ---------------------------------------------------------------- detail screen

/** Binds `fragment_detail`: header, read-only fields, action buttons and an optional row section. */
class DetailScreen(val b: FragmentDetailBinding, onRowClick: (Row) -> Unit = {}) {
    val state = StateView(b.state)
    val sectionAdapter = RowAdapter(onRowClick)
    private val inflater = LayoutInflater.from(b.root.context)

    init {
        b.sectionList.layoutManager = LinearLayoutManager(b.root.context)
        b.sectionList.adapter = sectionAdapter
    }

    fun header(title: String, subtitle: String?, status: String?, statusColor: Int?) {
        b.title.text = title
        b.subtitle.text = subtitle
        b.subtitle.isVisible = !subtitle.isNullOrBlank()
        b.status.isVisible = !status.isNullOrBlank()
        b.status.text = status
        statusColor?.let {
            b.status.setTextColor(it)
            b.status.backgroundTintList = android.content.res.ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(it, 0x22))
        }
    }

    private val fieldsMemo = RenderMemo()
    private val actionsMemo = RenderMemo()

    /** Re-inflates the field rows only when a label or value actually changed (live screens re-render every tick). */
    fun fields(items: List<Pair<String, String?>>) {
        if (!fieldsMemo.changed(items)) return
        b.fields.removeAllViews()
        items.forEach { (label, value) -> addField(b.fields, label, value) }
        b.fieldsCard.isVisible = items.isNotEmpty()
    }

    /**
     * Rebuilds the action buttons. With a [key] (everything the buttons and their click handlers depend on) the
     * rebuild is skipped while the key is unchanged; without one it always rebuilds (previous behaviour).
     */
    fun actions(key: Any? = null, build: ActionsBuilder.() -> Unit) {
        if (key != null && !actionsMemo.changed(key)) return
        if (key == null) actionsMemo.reset()
        b.actions.removeAllViews()
        ActionsBuilder(b.actions).build()
    }

    fun section(title: String?, rows: List<Row>, emptyText: String?) {
        b.sectionTitle.isVisible = title != null
        b.sectionTitle.text = title
        sectionAdapter.submitList(rows)
        b.sectionEmpty.isVisible = rows.isEmpty() && emptyText != null
        b.sectionEmpty.text = emptyText
    }

    private fun addField(parent: LinearLayout, label: String, value: String?) {
        val f = ItemFieldBinding.inflate(inflater, parent, false)
        f.fieldLabel.text = label
        f.fieldValue.text = value?.takeIf { it.isNotBlank() } ?: parent.context.getString(R.string.dash)
        parent.addView(f.root)
    }
}

class ActionsBuilder(private val parent: LinearLayout) {
    enum class Style { PRIMARY, SECONDARY, SOFT, DANGER }

    fun button(text: String, style: Style = Style.SECONDARY, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit): MaterialButton {
        val layout = when (style) {
            Style.PRIMARY -> R.layout.view_button_primary
            Style.SECONDARY -> R.layout.view_button_secondary
            Style.SOFT -> R.layout.view_button_soft
            Style.DANGER -> R.layout.view_button_danger
        }
        val btn = LayoutInflater.from(parent.context).inflate(layout, parent, false) as MaterialButton
        btn.text = text
        icon?.let { btn.setIconResource(it) }
        btn.isEnabled = enabled
        btn.setOnClickListener { onClick() }
        parent.addView(btn)
        return btn
    }

    fun note(text: String) {
        val tv = android.widget.TextView(parent.context)
        tv.setTextAppearance(R.style.TextAppearance_SBT_Caption)
        tv.text = text
        tv.setPadding(0, parent.resources.getDimensionPixelSize(R.dimen.space_sm), 0, 0)
        parent.addView(tv)
    }
}

// ---------------------------------------------------------------- dialogs

fun Context.pickOne(title: String, items: List<String>, checked: Int = -1, onPick: (Int) -> Unit) {
    MaterialAlertDialogBuilder(this)
        .setTitle(title)
        .setSingleChoiceItems(items.toTypedArray(), checked) { d, which -> d.dismiss(); onPick(which) }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

fun Fragment.inputDialog(
    title: String,
    hint: String,
    initial: String = "",
    positive: String,
    message: String? = null,
    required: Boolean = false,
    singleLine: Boolean = false,
    onOk: (String) -> Unit,
) {
    val b = DialogTextInputBinding.inflate(layoutInflater)
    b.inputLayout.hint = hint
    b.input.setText(initial)
    if (singleLine) { b.input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS; b.input.maxLines = 1 }
    val dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .apply { if (message != null) setMessage(message) }
        .setView(b.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(positive, null)
        .show()
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
        val text = b.input.text?.toString().orEmpty().trim()
        if (required && text.isEmpty()) { b.inputLayout.error = getString(R.string.error_required); return@setOnClickListener }
        dialog.dismiss()
        onOk(text)
    }
}

fun Fragment.dial(phone: String?) {
    if (phone.isNullOrBlank()) return
    runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.filter { it.isDigit() || it == '+' }))) }
}

fun Fragment.openInMaps(lat: Double, lng: Double, label: String) {
    val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})")
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }.onFailure { snack(R.string.error_generic) }
}
