using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Windows.Media.Control;

if (args.Length != 1 || !IPAddress.TryParse(args[0], out var address) ||
    address.Equals(IPAddress.Any) || address.Equals(IPAddress.IPv6Any))
{
    Console.Error.WriteLine("Usage: dotnet run --project tools/spotify-pc -- <PC LAN IP>");
    return 2;
}

const int port = 8765;
var path = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
    "HomeDeck", "SpotifyPc", Convert.ToHexString(address.GetAddressBytes()));
Directory.CreateDirectory(path);
var certificateFile = Path.Combine(path, "pc.pfx");
if (!File.Exists(certificateFile))
{
    using var key = RSA.Create(2048);
    var request = new CertificateRequest("CN=HomeDeck Spotify PC", key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
    var names = new SubjectAlternativeNameBuilder();
    names.AddIpAddress(address);
    request.CertificateExtensions.Add(names.Build());
    request.CertificateExtensions.Add(new X509KeyUsageExtension(
        X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
    using var generated = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-5), DateTimeOffset.UtcNow.AddYears(2));
    SaveNew(certificateFile, generated.Export(X509ContentType.Pfx));
}
using var certificate = X509CertificateLoader.LoadPkcs12FromFile(certificateFile, null);
var tokenFile = Path.Combine(path, "pairing-token");
if (!File.Exists(tokenFile))
    SaveNew(tokenFile, RandomNumberGenerator.GetBytes(32));
var token = Convert.ToHexString(File.ReadAllBytes(tokenFile));
var authorization = System.Text.Encoding.ASCII.GetBytes("Bearer " + token);
var endpoint = new UriBuilder(Uri.UriSchemeHttps, address.ToString(), port).Uri;
var fingerprint = certificate.GetCertHashString(HashAlgorithmName.SHA256);
var manager = await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();

var builder = WebApplication.CreateSlimBuilder();
builder.Logging.ClearProviders();
builder.WebHost.ConfigureKestrel(server =>
{
    server.AddServerHeader = false;
    server.Limits.MaxRequestBodySize = 1024;
    server.Listen(address, port, listen => listen.UseHttps(certificate));
});
var app = builder.Build();
app.Use(async (context, next) =>
{
    var header = context.Request.Headers.Authorization.ToString();
    if (header.Length != authorization.Length || !CryptographicOperations.FixedTimeEquals(
        authorization, System.Text.Encoding.ASCII.GetBytes(header)))
    {
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }
    context.Response.Headers.CacheControl = "no-store";
    await next(context);
});

GlobalSystemMediaTransportControlsSession? SpotifySession() => manager.GetSessions()
    .Where(session => session.SourceAppUserModelId.Equals("Spotify.exe", StringComparison.OrdinalIgnoreCase) ||
        session.SourceAppUserModelId.Equals("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify", StringComparison.OrdinalIgnoreCase))
    .OrderByDescending(session => session.GetPlaybackInfo()?.PlaybackStatus ==
        GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing)
    .FirstOrDefault();

app.MapGet("/v1/spotify", async () =>
{
    var session = SpotifySession();
    if (session == null)
        return Results.Ok(new { available = false });
    var props = await session.TryGetMediaPropertiesAsync();
    var playback = session.GetPlaybackInfo();
    return Results.Ok(new
    {
        available = true,
        title = props?.Title ?? "",
        artist = props?.Artist ?? "",
        playing = playback?.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing,
        canToggle = playback != null && (playback.Controls.IsPlayPauseToggleEnabled ||
            (playback.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing
                ? playback.Controls.IsPauseEnabled : playback.Controls.IsPlayEnabled)),
        canPrevious = playback?.Controls.IsPreviousEnabled ?? false,
        canNext = playback?.Controls.IsNextEnabled ?? false,
    });
});

app.MapPost("/v1/spotify/{action}", async (string action) =>
{
    if (action is not ("toggle" or "previous" or "next"))
        return Results.NotFound();
    var session = SpotifySession();
    var playback = session?.GetPlaybackInfo();
    if (session == null || playback == null)
        return Results.Conflict();
    var controls = playback.Controls;
    var playing = playback.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
    var accepted = action switch
    {
        "toggle" when controls.IsPlayPauseToggleEnabled => await session.TryTogglePlayPauseAsync(),
        "toggle" when playing && controls.IsPauseEnabled => await session.TryPauseAsync(),
        "toggle" when !playing && controls.IsPlayEnabled => await session.TryPlayAsync(),
        "previous" when controls.IsPreviousEnabled => await session.TrySkipPreviousAsync(),
        "next" when controls.IsNextEnabled => await session.TrySkipNextAsync(),
        _ => false,
    };
    return accepted ? Results.NoContent() : Results.Conflict();
});

await app.StartAsync();
Console.WriteLine("Paste this pairing code in HomeDeck Settings. Keep it private.");
Console.WriteLine($"{endpoint}|{fingerprint}|{token}");
await app.WaitForShutdownAsync();
return 0;

static void SaveNew(string path, byte[] data)
{
    // Never replace pairing credentials that another running instance already created.
    using var file = new FileStream(path, FileMode.CreateNew, FileAccess.Write);
    file.Write(data);
}