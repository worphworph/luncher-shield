package com.luncher.launcher.settings

/** One user-approved batch; all observations are transient and only within this action. */
internal object CachedStopBatch {
    enum class Outcome(val description:String) {
        STOPPED("Stopped"), ALREADY_STOPPED("Already stopped"), NO_LONGER_ELIGIBLE("No longer cached / protected"),
        CHANGED("Process changed; not stopped"), UNAVAILABLE("Unavailable / timeout; unconfirmed"),
        FAILED("Still running; stop failed"), RESTARTED("Restarted; running again"),
        UNCONFIRMED_GONE("No longer running; stop unconfirmed"), UNCONFIRMED_CHANGED("Process changed; stop unconfirmed");
        companion object { fun decode(value:String?)=entries.firstOrNull { it.name==value } ?: UNAVAILABLE }
    }
    enum class Command { COMPLETED, FAILED, UNAVAILABLE }
    data class Snapshot(val pids:Map<String,Set<Int>>,val cached:Set<String>)
    fun run(approved:Map<String,Set<Int>>, read:()->Snapshot?,eligible:(String)->Boolean,
            stop:(String,Set<Int>)->Outcome):Map<String,Outcome> {
        val initial=read()
        return approved.mapValues { (name,expected) ->
            if(Thread.currentThread().isInterrupted || initial==null) Outcome.UNAVAILABLE
            else if(!eligible(name)) Outcome.NO_LONGER_ELIGIBLE
            else precheck(name,expected,initial) ?: stop(name,expected)
        }
    }

    /** A package or PID which changed since confirmation is not a newly authorized target. */
    private fun precheck(name:String,expected:Set<Int>,snapshot:Snapshot):Outcome? {
        val current=snapshot.pids[name].orEmpty()
        return when {
            current.isEmpty() -> Outcome.ALREADY_STOPPED
            expected.isEmpty() -> Outcome.UNAVAILABLE
            name !in snapshot.cached -> Outcome.NO_LONGER_ELIGIBLE
            current!=expected -> Outcome.CHANGED
            else -> null
        }
    }

    /** The shell service independently takes its own fresh snapshot directly before am.
     * Never repeat the stop command, even if its result was uncertain. */
    fun stopOne(name:String,expected:Set<Int>,read:()->Snapshot?,stillEligible:()->Boolean={true},command:()->Command):Outcome {
        val before=read() ?: return Outcome.UNAVAILABLE
        precheck(name,expected,before)?.let { return it }
        if(Thread.currentThread().isInterrupted) return Outcome.UNAVAILABLE
        if(!stillEligible()) return Outcome.NO_LONGER_ELIGIBLE
        if(Thread.currentThread().isInterrupted) return Outcome.UNAVAILABLE
        val result=command()
        val after=read() ?: return Outcome.UNAVAILABLE
        val remaining=after.pids[name].orEmpty()
        return when {
            remaining.isEmpty() -> if(result==Command.COMPLETED) Outcome.STOPPED else Outcome.UNCONFIRMED_GONE
            remaining.intersect(expected).isEmpty() -> if(result==Command.COMPLETED) Outcome.RESTARTED else Outcome.UNCONFIRMED_CHANGED
            result==Command.UNAVAILABLE -> Outcome.UNAVAILABLE
            else -> Outcome.FAILED
        }
    }
}
