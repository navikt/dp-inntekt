package no.nav.dagpenger.inntekt

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authentication
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.plugins.callid.callId
import io.ktor.server.request.httpMethod
import io.prometheus.metrics.core.metrics.Counter
import tools.jackson.databind.DatabindException

private val logger = KotlinLogging.logger {}

const val UGYLDIG_REQUEST = "inntekt_ugyldig_request"
private val ugyldigRequestCounter =
    Counter
        .builder()
        .name(UGYLDIG_REQUEST)
        .help("Antall requests avvist fordi body ikke kunne leses, fordelt på kaller og felt")
        .labelNames("kaller", "felt", "aarsak")
        .register()

/**
 * Logger og teller en avvist request uten å eksponere verdier fra body (kan inneholde personopplysninger).
 * Feltstien (f.eks. `virksomheter.inntekter.beskrivelse`) peker ut hvilket felt kaller har feil i.
 */
internal fun ApplicationCall.registrerUgyldigRequest(cause: Throwable) {
    val kaller = kaller()
    val databindFeil = cause.rotårsaker().filterIsInstance<DatabindException>().lastOrNull()
    val felt = databindFeil?.feltsti().sikkerLabel()
    val aarsak = databindFeil?.javaClass?.simpleName ?: cause.javaClass.simpleName

    ugyldigRequestCounter.labelValues(kaller, felt, aarsak).inc()
    logger.warn {
        "Ugyldig request: kaller=$kaller metode=${request.httpMethod.value} " +
            "path=${request.local.uri.maskertPath()} callId=$callId felt=$felt aarsak=$aarsak"
    }
}

private val tillattLabel = Regex("[A-Za-z0-9_.]{1,100}")
private val pathSegmentMedId = Regex("/uklassifisert/[^/?]+")

// Feltnavn kan komme fra klientens JSON (ukjente felter), så alt utenfor et trygt tegnsett blir "ukjent".
internal fun String?.sikkerLabel(): String = this?.takeIf { tillattLabel.matches(it) } ?: "ukjent"

internal fun String.maskertPath(): String = substringBefore('?').replace(pathSegmentMedId, "/uklassifisert/{inntektId}")

private fun DatabindException.feltsti(): String =
    path
        .mapNotNull { it.propertyName }
        .joinToString(".")

private fun Throwable.rotårsaker(): Sequence<Throwable> = generateSequence(this) { it.cause?.takeIf { c -> c !== it } }

private fun ApplicationCall.kaller(): String =
    authentication
        .principal<JWTPrincipal>()
        ?.payload
        ?.getClaim("azp_name")
        ?.asString()
        .sikkerLabel()
