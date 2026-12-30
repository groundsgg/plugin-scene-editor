package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.dialogue.core.port.*
import gg.grounds.dialogue.core.runtime.*
import gg.grounds.dialogue.core.text.*
import gg.grounds.dialogue.core.validation.ValidatedDialogue
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * The preview thread owns all SDK work, including typing timers. Closing it invalidates callbacks.
 */
internal class PreviewDialogue(
    content: ValidatedDialogue,
    locale: String,
    private val paint: (DialogueView) -> Unit,
) : AutoCloseable {
    private class Clock : DialogueScheduler {
        private var now = 0L
        private val timers = java.util.TreeMap<Long, MutableList<Runnable>>()

        override fun nanoTime() = now

        override fun execute(command: Runnable) = command.run()

        override fun schedule(delay: Duration, command: Runnable): DialogueScheduler.ScheduledTask {
            val deadline = now + delay.toNanos()
            val list = timers.getOrPut(deadline) { mutableListOf() }
            list += command
            return DialogueScheduler.ScheduledTask { list.remove(command) }
        }

        fun advance(time: Long) {
            now = time
            while (timers.isNotEmpty() && timers.firstKey() <= now) timers
                .pollFirstEntry()
                .value
                .toList()
                .forEach { it.run() }
        }
    }

    private val clock = Clock()
    private val runtime = DialogueRuntime.create(RuntimeOptions.defaults(clock))
    private var impulse = 0L
    private var closed = false
    private val renderer =
        object : DialogueRenderer.PresentationHandle {
            override fun replace(view: DialogueView): CompletableFuture<Void> {
                if (!closed) paint(view)
                return CompletableFuture.completedFuture(null)
            }

            override fun reconfigure(
                preferences: PresentationPreferences
            ): CompletableFuture<Void> = CompletableFuture.completedFuture(null)

            override fun closeAsync(): CompletableFuture<Void> =
                CompletableFuture.completedFuture(null)
        }
    private val actions =
        object : ActionHandler {
            override fun execute(request: ActionHandler.ActionRequest) =
                CompletableFuture.completedFuture(ActionHandler.ActionResult.UNAVAILABLE)

            override fun reconcile(reference: ActionHandler.ActionRef) =
                CompletableFuture.completedFuture(ActionHandler.ActionStatus.UNAVAILABLE)
        }
    private val host = content.catalog
    private val fallback = content.definition.locales.defaultTag
    private val services =
        HostBindings(
            host.generation,
            host.conditions.mapValues {
                ConditionProvider {
                    CompletableFuture.completedFuture(ConditionProvider.ConditionResult.UNAVAILABLE)
                }
            },
            host.actions.mapValues { actions },
            { CompletableFuture.completedFuture(OutcomeSink.OutcomeResult.ACKNOWLEDGED) },
            TextResolver.catalogue(content.texts, fallback),
            { CompletableFuture.completedFuture(renderer) },
            null,
            host.capabilities,
        )
    private val started =
        runtime
            .start(
                DialogueStart(
                    UUID.randomUUID().toString(),
                    "preview",
                    1,
                    content,
                    services,
                    emptyMap(),
                    LocaleContext(locale, 0, fallback),
                    PresentationPreferences("hud", Duration.ofMillis(35), false, emptyMap()),
                    CancellationToken(),
                    0,
                )
            )
            .toCompletableFuture()

    private fun handle() = (started.getNow(null) as? DialogueStartResult.Started)?.handle

    private var completion: CompletableFuture<DialogueEnd>? = null

    fun frame(elapsed: Long): String? {
        check(!closed)
        clock.advance(elapsed)
        val session =
            handle() ?: if (started.isDone) throw StoryProblem("dialogue.start") else return null
        val end = completion ?: session.completion().toCompletableFuture().also { completion = it }
        if (!end.isDone) return null
        if (end.getNow(null)?.reason != DialogueEndReason.COMPLETED)
            throw StoryProblem("dialogue.end")
        return session.snapshot().nodeId
    }

    fun input(delta: Int) {
        if (closed) return
        val session = handle() ?: return
        val view = session.snapshot()
        val stamp = DialogueInput.InputStamp(view.sessionId, view.renderRevision, ++impulse)
        if (delta == 0) session.submit(DialogueInput.Confirm(stamp, view.selectedChoiceId))
        else if (view.choices.isNotEmpty()) {
            val i = view.choices.indexOfFirst { it.id == view.selectedChoiceId }
            val index = Math.floorMod((if (i < 0 && delta < 0) 0 else i) + delta, view.choices.size)
            session.submit(DialogueInput.Select(stamp, view.choices[index].id))
        }
    }

    override fun close() {
        closed = true
        runtime.closeAsync()
    }
}
