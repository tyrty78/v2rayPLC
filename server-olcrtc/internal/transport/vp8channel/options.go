package vp8channel

import (
	"github.com/openlibrecommunity/olcrtc/internal/transport"
)

const (
	defaultFPS       = 30
	defaultBatchSize = 64
)

// Options tunes the vp8channel transport. Zero values fall back to documented defaults.
type Options struct {
	FPS       int
	BatchSize int
	// MaxFrameSize bounds one emitted VP8 sample in bytes. It sets the
	// ceiling on how many KCP segments a single sample can coalesce, so
	// throughput is roughly MaxFrameSize*fps: a cap that fits exactly one
	// segment wastes the frame budget, and one far above what the SFU
	// forwards in a frame gets dropped whole. Zero selects the package
	// default; the value is clamped to [MinMaxFrameSize, MaxMaxFrameSize].
	MaxFrameSize int
	// SndWnd overrides the bulk KCP send window in segments. Zero derives it
	// from FPS and MaxFrameSize, which is what keeps the unacknowledged window
	// within what the media path can drain; a manual value is only useful for
	// experiments on a path whose round-trip time is very different.
	SndWnd int
}

// TransportOptions marks Options as belonging to the transport options family.
func (Options) TransportOptions() {}

// withDefaults fills unset Options fields with the package defaults. FPS is
// clamped rather than merely defaulted: the writer loop derives its ticker
// period from it, and both a zero and an absurdly large value produce a
// zero-length tick. MaxFrameSize is clamped to the range the wire format can
// use: below it a sample cannot carry even one KCP segment, above it a single
// sample fragments into a burst the SFU is known to drop whole.
func (o Options) withDefaults() Options {
	o.FPS = transport.NormalizeFPS(o.FPS, defaultFPS)
	if o.BatchSize <= 0 {
		o.BatchSize = defaultBatchSize
	}
	if o.MaxFrameSize <= 0 {
		o.MaxFrameSize = DefaultMaxFrameSize
	}
	o.MaxFrameSize = min(max(o.MaxFrameSize, MinMaxFrameSize), MaxMaxFrameSize)
	if o.SndWnd <= 0 {
		o.SndWnd = deriveSndWnd(o.FPS, o.MaxFrameSize)
	}
	o.SndWnd = min(max(o.SndWnd, MinSndWnd), MaxSndWnd)
	return o
}

func optionsFrom(cfg transport.Config) (Options, error) {
	opts, err := transport.OptionsAs[Options](cfg, "vp8channel")
	if err != nil {
		return Options{}, err
	}
	return opts.withDefaults(), nil
}
