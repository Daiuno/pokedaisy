# ruby scripts/check_fusion_readonly_downloads.rb linux/pc_games/pokedaisy_companion.rb
# Infinite Fusion's download into its own game folder, against a folder that refuses the write (a read-only /game, a
# folder the player cannot write): the preload turns only that Errno into the nil the game already reads as "not
# downloaded", keeps the download itself, and leaves every other failure alone.
module Graphics
  def self.update(*) = nil
  def self.frame_count = 0
end

module Input
  def self.trigger?(*) = false
end

module System
  def self.puts(*) = nil
end

# The game's own download path, as Infinite Fusion writes it (HttpCalls.rb): the write is not rescued there, so an
# Errno::EACCES ends the run.
DOWNLOADED = []
def download_file(url, path)
  # The game's own signature: two Strings. Anything else is the wrapper's mistake, as it is in the game (a TypeError
  # before the download even starts), so the check fails on it instead of passing.
  raise TypeError, 'url' unless url.is_a?(String)
  raise TypeError, 'path' unless path.is_a?(String)
  DOWNLOADED << [url, path]
  raise Errno::EACCES, path if $readonly
  raise Errno::ENOENT, path if $missing
  :written
end
Object.send(:private, :download_file)

load ARGV.fetch(0)
P = PokeDaisyCompanion

$readonly = false
$missing = false
2.times { P.hook_fusion_readonly_downloads } # the second call is a no-op, never a double wrap

raise 'a writable folder was not written' unless download_file('http://x/Settings.rb', 'Data/Scripts/DownloadedSettings.rb') == :written
raise 'the download was skipped' unless DOWNLOADED.size == 1

$readonly = true
result = begin
  download_file('http://x/Settings.rb', 'Data/Scripts/DownloadedSettings.rb')
rescue Errno::EACCES
  :raised
end
raise "a read-only folder still raised (#{result.inspect})" unless result.nil?
raise 'the download itself was dropped' unless DOWNLOADED.size == 2
raise 'the write path lost its visibility' unless Object.private_method_defined?(:download_file)

# Every other failure is the game's own and still raises.
$readonly = false
$missing = true
raised = begin
  download_file('http://x/Settings.rb', 'Data/Scripts/DownloadedSettings.rb')
rescue Errno::ENOENT
  true
end
raise 'another Errno was swallowed' unless raised

# A game without the method: the hook does nothing, and nothing doubles.
Object.send(:remove_const, :DOWNLOADED)
puts 'ok: only a refused write into the game folder is dropped, and the download itself is kept'
