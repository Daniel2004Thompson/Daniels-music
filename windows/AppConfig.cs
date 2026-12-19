using System.Reflection;

namespace DanielsMusic;

public static class AppConfig
{
    public static string AppVersion
    {
        get
        {
            var version = Assembly.GetExecutingAssembly().GetName().Version;
            return version != null
                ? $"{version.Major}.{version.Minor}.{version.Build}"
                : "14.1.0";
        }
    }

    public static string UserAgent => $"DanielsMusic/{AppVersion}";

    public static string NeonAuthUrl => ReadMetadata("NeonAuthURL");

    public static string NeonDataApiUrl => ReadMetadata("NeonDataAPIURL");

    private static string ReadMetadata(string name)
    {
        try
        {
            var assembly = Assembly.GetExecutingAssembly();
            foreach (var attribute in assembly.GetCustomAttributes<AssemblyMetadataAttribute>())
            {
                if (string.Equals(attribute.Key, name, StringComparison.Ordinal))
                {
                    return attribute.Value ?? "";
                }
            }
        }
        catch
        {
            // Missing metadata disables account features.
        }
        return "";
    }
}
