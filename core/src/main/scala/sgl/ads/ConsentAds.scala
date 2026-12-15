package sgl.ads

/** Optional capability of an Ads backend: the privacy message that some regions
  * require before ads (with AdMob: Google's User Messaging Platform).
  *
  * The game decides when: it calls updateConsent once per launch before its
  * first ad, shows the form at a good moment if isConsentFormReady, and loads
  * ads only once canRequestAds. Where no message is required, canRequestAds
  * becomes true after updateConsent and no form is ever ready.
  *
  * Callbacks get a native error code, 0 for none, and come on a native thread
  * (Android: the UI thread). Calling any of these methods is safe from the game
  * loop, and the status can be polled at any time.
  */
trait ConsentAds {
  /** Asks for the current requirements, and loads the form if one must be shown.
    * May be called again after an error. */
  def updateConsent(onDone: (Int) => Unit): Unit

  /** Whether ads may be requested: the choice was made, or none is required.
    * Before updateConsent it is false. */
  def canRequestAds: Boolean

  /** The form must be shown before ads, and it is loaded. */
  def isConsentFormReady: Boolean

  /** Shows the form over the game. Returns false, without a callback, if none is ready. */
  def showConsentForm(onClosed: (Int) => Unit): Boolean

  /** The game must offer a way to change the choice (a button calling showPrivacyOptions). */
  def isPrivacyOptionsRequired: Boolean

  def showPrivacyOptions(onClosed: (Int) => Unit): Unit

  /** Diagnostics for an updateConsent error, whose native code alone does not say what went wrong
    * (with AdMob, error 2 covers any network or server answer). Sends the backend's consent request
    * again on the side, without changing any consent state, and reports what came back. It never
    * replaces updateConsent: ads still wait for it.
    *
    * Calls onResult once, on a native thread. Returns false, without a callback, where the backend
    * has no such probe. Meant to run rarely: once per launch, after a failure. */
  def probeConsentRequest(onResult: (ConsentProbe) => Unit): Boolean = false
}

/** What a side request to the consent server got (ConsentAds.probeConsentRequest). Text fields are
  * short, one line, and empty when there is nothing to say.
  *
  * @param httpCode the server's HTTP status, -1 when no answer came (see error)
  * @param latencyMs time from the request to the answer or the error
  * @param error the exception that ended the request, as "Class: message"
  * @param cause the deepest cause of that exception, as "Class: message", when it has one
  * @param bodyStart the start of the answer (the error answer for a status other than 200)
  * @param answerParsed the answer is the JSON the consent SDK expects
  * @param signal the server's consent signal from that JSON, e.g. CONSENT_SIGNAL_NOT_REQUIRED
  * @param controlCode HTTP status of a plain request to another server of the same company, -1 when
  *   no answer came: tells a blocked consent server from no connection at all
  * @param controlError the exception of that control request
  * @param network the transport of the active network: wifi, cellular, ethernet, other, none
  * @param vpn the active network goes through a VPN
  * @param privateDns the system's private DNS: the server's host name, "auto" when on without a
  *   name, "off", or "" when unknown
  */
final case class ConsentProbe(
  httpCode: Int,
  latencyMs: Long,
  error: String,
  cause: String,
  bodyStart: String,
  answerParsed: Boolean,
  signal: String,
  controlCode: Int,
  controlError: String,
  network: String,
  vpn: Boolean,
  privateDns: String)
